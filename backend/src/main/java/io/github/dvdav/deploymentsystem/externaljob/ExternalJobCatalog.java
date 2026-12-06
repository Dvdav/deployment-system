package io.github.dvdav.deploymentsystem.externaljob;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dvdav.deploymentsystem.integration.CheckResult;
import io.github.dvdav.deploymentsystem.integration.DependencyGuard;
import io.github.dvdav.deploymentsystem.integration.DependencyGuard.Kind;
import io.github.dvdav.deploymentsystem.integration.DependencyGuard.Reference;
import io.github.dvdav.deploymentsystem.integration.DependencyGuard.Target;
import io.github.dvdav.deploymentsystem.integration.IntegrationUrl;
import io.github.dvdav.deploymentsystem.security.EncryptionService.Payload;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static io.github.dvdav.deploymentsystem.externaljob.ExternalJobContractRevision.Contract;
import static io.github.dvdav.deploymentsystem.externaljob.ExternalJobDefinition.*;

@Repository
public class ExternalJobCatalog {
    private static final String CONNECTION_VIEW = """
            id, name, url, description, status, version, credentials_revision,
            check_status, last_checked_at, last_check_error_code, archived_at
            """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate writes;
    private final DependencyGuard dependencies;
    private final JobContractSnapshot snapshots;

    ExternalJobCatalog(JdbcTemplate jdbc, PlatformTransactionManager transactions, ObjectMapper json,
                       DependencyGuard dependencies) {
        this.jdbc = jdbc;
        this.writes = new TransactionTemplate(transactions);
        this.writes.setTimeout(10);
        this.dependencies = dependencies;
        this.snapshots = new JobContractSnapshot(json);
    }

    public Optional<ExternalJobConnection> connection(UUID id) {
        return findConnection(id, false);
    }

    public List<ExternalJobConnection> connections(boolean includeArchived) {
        return jdbc.query("SELECT " + CONNECTION_VIEW + """
                FROM external_job_connection WHERE engine = 'JENKINS' AND (? OR status = 'ACTIVE')
                ORDER BY status, lower(name), name, id
                """, (row, index) -> connectionRow(row), includeArchived);
    }

    public Optional<ExternalJobConnection.Credentials> credentials(UUID id) {
        return jdbc.query("SELECT " + CONNECTION_VIEW + """
                , key_id, nonce, ciphertext FROM external_job_connection WHERE id = ? AND status = 'ACTIVE'
                """, (row, i) -> new ExternalJobConnection.Credentials(connectionRow(row),
                        new Payload(row.getString("key_id"), row.getBytes("nonce"), row.getBytes("ciphertext"))), id)
                .stream().findFirst();
    }

    public List<ExternalJobDefinition> jobs(UUID connectionId, boolean includeArchived) {
        return jdbc.query("""
                SELECT * FROM external_job_definition WHERE connection_id = ? AND (? OR status = 'ACTIVE')
                ORDER BY status, external_id, id
                """, (row, index) -> jobRow(row), connectionId, includeArchived);
    }

    public Optional<ExternalJobDefinition> job(UUID connectionId, UUID id) {
        return findJob(connectionId, id, false);
    }

    /** The caller obtains verified credentials and job metadata before entering this transaction. */
    public ExternalJobConnection createJenkinsConnection(UUID id, String name, String url, String description,
                                                         Payload encrypted, List<JobRegistration> initialJobs) {
        List<JobRegistration> verifiedJobs = List.copyOf(initialJobs);
        if (verifiedJobs.isEmpty()) {
            throw new IllegalArgumentException("Register at least one Jenkins job.");
        }
        String normalizedUrl = IntegrationUrl.normalize(url).toASCIIString();
        return tx(() -> {
            jdbc.update("""
                    INSERT INTO external_job_connection (id, engine, name, url, description, key_id, nonce, ciphertext)
                    VALUES (?, 'JENKINS', ?, ?, ?, ?, ?, ?)
                    """, id, name.strip(), normalizedUrl, description, encrypted.keyId(), encrypted.nonce(), encrypted.ciphertext());
            for (JobRegistration registration : verifiedJobs) {
                createJob(id, registration);
            }
            return connection(id).orElseThrow();
        });
    }

    public ExternalJobConnection updateConnection(UUID id, long expectedVersion, String name, String description) {
        return tx(() -> {
            ExternalJobConnection connection = lockConnection(id);
            requireVersion(connection.version(), expectedVersion);
            jdbc.update("""
                    UPDATE external_job_connection SET name = ?, description = ?, updated_at = now(), version = version + 1
                    WHERE id = ?
                    """, name.strip(), description, id);
            return connection(id).orElseThrow();
        });
    }

    public ExternalJobDefinition registerJenkinsJob(UUID connectionId, long checkedCredentialsRevision,
                                                    Long confirmedArchiveVersion, JobRegistration registration) {
        return tx(() -> {
            ExternalJobConnection parent = lockConnection(connectionId);
            requireVersion(parent.credentialsRevision(), checkedCredentialsRevision);
            var prior = findJobByExternalId(connectionId, registration.externalId());
            if (prior.isEmpty()) {
                if (confirmedArchiveVersion != null) {
                    throw conflict("VERSION_CONFLICT", "The archived job changed.");
                }
                return createJob(connectionId, registration);
            }
            ExternalJobDefinition existing = prior.orElseThrow();
            if (existing.active()) {
                throw conflict("EXTERNAL_JOB_EXISTS", "An active job already uses this path.");
            }
            if (confirmedArchiveVersion == null || existing.version() != confirmedArchiveVersion) {
                throw conflict("RESTORE_CONFIRMATION_REQUIRED", "Confirm restoration of the current archived job.");
            }
            return configureJob(existing, registration);
        });
    }

    public ExternalJobDefinition confirmJenkinsJobType(UUID connectionId, UUID jobId, long expectedVersion,
                                                       long checkedCredentialsRevision, JobRegistration registration) {
        return tx(() -> {
            ExternalJobConnection parent = lockConnection(connectionId);
            requireVersion(parent.credentialsRevision(), checkedCredentialsRevision);
            ExternalJobDefinition job = lockJob(connectionId, jobId);
            requireActive(job.active());
            requireVersion(job.version(), expectedVersion);
            if (!job.externalId().equals(registration.externalId()) || job.type() == registration.type()) {
                throw conflict("VERSION_CONFLICT", "The checked job identity or type changed.");
            }
            return configureJob(job, registration);
        });
    }

    public Optional<ExternalJobContractRevision> currentContract(UUID connectionId, UUID jobId, String branch) {
        return job(connectionId, jobId).filter(ExternalJobDefinition::active)
                .flatMap(current -> latestContract(current, branchKey(current.type(), branch)));
    }

    public ExternalJobContractRevision publishContract(UUID connectionId, UUID jobId, long expectedJobVersion,
                                                       long checkedCredentialsRevision, String branch,
                                                       UUID expectedRevisionId, Contract contract) {
        return tx(() -> {
            ExternalJobConnection parent = lockConnection(connectionId);
            requireVersion(parent.credentialsRevision(), checkedCredentialsRevision);
            ExternalJobDefinition job = lockJob(connectionId, jobId);
            requireActive(job.active());
            requireVersion(job.version(), expectedJobVersion);
            if (job.detectedType() != null) {
                throw conflict("EXTERNAL_JOB_TYPE_CHANGED", "Confirm the current job type before synchronizing.");
            }
            String branchKey = branchKey(job.type(), branch);
            var latest = latestContract(job, branchKey);
            var candidate = snapshots.encode(contract);
            if (latest.isPresent() && latest.orElseThrow().hash().equals(candidate.hash())) {
                return latest.orElseThrow();
            }
            if (!Objects.equals(latest.map(ExternalJobContractRevision::id).orElse(null), expectedRevisionId)) {
                throw conflict("CONTRACT_REVISION_CONFLICT", "The saved job contract changed during synchronization.");
            }
            return append(job, branchKey, candidate, latest);
        });
    }

    public List<ExternalJobContractRevision> history(UUID jobId) {
        return jdbc.query("""
                SELECT * FROM external_job_contract_revision WHERE job_definition_id = ?
                ORDER BY type_revision, branch, revision
                """, (row, index) -> revisionRow(row), jobId);
    }

    public void archiveConnection(UUID connectionId, long expectedVersion) {
        tx(() -> {
            ExternalJobConnection connection = lockConnection(connectionId);
            requireVersion(connection.version(), expectedVersion);
            var activeJobs = jdbc.query("""
                    SELECT * FROM external_job_definition WHERE connection_id = ? AND status = 'ACTIVE'
                    ORDER BY id FOR UPDATE
                    """, (row, index) -> jobRow(row), connectionId);
            var references = new ArrayList<>(dependencies.activeReferences(new Target(Kind.EXTERNAL_JOB_CONNECTION, connectionId)));
            activeJobs.forEach(job -> references.addAll(dependencies.activeReferences(new Target(Kind.EXTERNAL_JOB_DEFINITION, job.id()))));
            requireNoDependencies(references);
            jdbc.update("""
                    UPDATE external_job_definition SET status = 'INACTIVE', last_archived_at = now(),
                    updated_at = now(), version = version + 1 WHERE connection_id = ? AND status = 'ACTIVE'
                    """, connectionId);
            jdbc.update("""
                    UPDATE external_job_connection SET status = 'INACTIVE', archived_at = now(),
                    updated_at = now(), version = version + 1 WHERE id = ?
                    """, connectionId);
            return null;
        });
    }

    public void archiveJob(UUID connectionId, UUID jobId, long expectedVersion) {
        tx(() -> {
            ExternalJobDefinition job = lockActiveJobForDependency(connectionId, jobId);
            requireVersion(job.version(), expectedVersion);
            if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM external_job_definition
                    WHERE connection_id = ? AND status = 'ACTIVE' AND id <> ?)
                    """, Boolean.class, connectionId, jobId))) {
                throw conflict("LAST_ACTIVE_JOB", "Archive the connection to archive its last active job.");
            }
            requireNoDependencies(dependencies.activeReferences(new Target(Kind.EXTERNAL_JOB_DEFINITION, jobId)));
            jdbc.update("""
                    UPDATE external_job_definition SET status = 'INACTIVE', last_archived_at = now(),
                    updated_at = now(), version = version + 1 WHERE id = ?
                    """, jobId);
            return null;
        });
    }

    /** Hold the parent lock before acquiring children in PostgreSQL UUID order in the dependency transaction. */
    public ExternalJobDefinition lockActiveJobForDependency(UUID connectionId, UUID jobId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A dependency must be linked within a transaction.");
        }
        lockConnection(connectionId);
        ExternalJobDefinition job = lockJob(connectionId, jobId);
        requireActive(job.active());
        return job;
    }

    private ExternalJobDefinition createJob(UUID connectionId, JobRegistration registration) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO external_job_definition (id, connection_id, engine, external_id, external_name, job_type)
                VALUES (?, ?, 'JENKINS', ?, ?, ?)
                """, id, connectionId, registration.externalId(), registration.externalName(), registration.type().name());
        ExternalJobDefinition job = job(connectionId, id).orElseThrow();
        saveInitialContract(job, registration);
        return job;
    }

    private ExternalJobDefinition configureJob(ExternalJobDefinition previous, JobRegistration registration) {
        long typeIncrement = previous.type() == registration.type() ? 0 : 1;
        jdbc.update("""
                UPDATE external_job_definition SET status = 'ACTIVE', external_name = ?, job_type = ?, detected_job_type = NULL,
                type_revision = type_revision + ?, version = version + 1, updated_at = now(),
                check_status = NULL, last_checked_at = NULL, last_check_error_code = NULL,
                check_started_at = NULL, check_order = nextval('external_job_check_order')
                WHERE id = ?
                """, registration.externalName(), registration.type().name(), typeIncrement, previous.id());
        ExternalJobDefinition current = job(previous.connectionId(), previous.id()).orElseThrow();
        saveInitialContract(current, registration);
        return current;
    }

    private void saveInitialContract(ExternalJobDefinition job, JobRegistration registration) {
        if (registration.type() == JobType.PIPELINE) {
            var candidate = snapshots.encode(registration.initialContract());
            var latest = latestContract(job, "");
            if (latest.isEmpty() || !latest.orElseThrow().hash().equals(candidate.hash())) {
                append(job, "", candidate, latest);
            }
        }
    }

    private Optional<ExternalJobContractRevision> latestContract(ExternalJobDefinition job, String branchKey) {
        return jdbc.query("""
                SELECT * FROM external_job_contract_revision
                WHERE job_definition_id = ? AND type_revision = ? AND branch = ? ORDER BY revision DESC LIMIT 1
                """, (row, index) -> revisionRow(row), job.id(), job.typeRevision(), branchKey).stream().findFirst();
    }

    private ExternalJobContractRevision append(ExternalJobDefinition job, String branchKey,
                                               JobContractSnapshot.Snapshot snapshot, Optional<ExternalJobContractRevision> latest) {
        long next = latest.map(ExternalJobContractRevision::revision).orElse(0L) + 1;
        return jdbc.queryForObject("""
                INSERT INTO external_job_contract_revision (id, job_definition_id, type_revision, job_type, branch,
                    revision, parameter_snapshot, contract_hash)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?) RETURNING *
                """, (row, index) -> revisionRow(row), UUID.randomUUID(), job.id(), job.typeRevision(), job.type().name(),
                branchKey, next, snapshot.json(), snapshot.hash());
    }

    private static String branchKey(JobType type, String branch) {
        if (type == JobType.PIPELINE && branch == null) {
            return "";
        }
        if (type == JobType.MULTIBRANCH && branch != null && !branch.isBlank() && branch.length() <= 512
                && branch.chars().noneMatch(Character::isISOControl)) {
            return branch;
        }
        throw new IllegalArgumentException("The job contract branch does not match the job type.");
    }

    private Optional<ExternalJobConnection> findConnection(UUID id, boolean lock) {
        return jdbc.query("SELECT " + CONNECTION_VIEW + " FROM external_job_connection WHERE id = ?"
                + (lock ? " FOR UPDATE" : ""), (row, index) -> connectionRow(row), id).stream().findFirst();
    }

    private Optional<ExternalJobDefinition> findJob(UUID connection, UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM external_job_definition WHERE connection_id = ? AND id = ?"
                + (lock ? " FOR UPDATE" : ""), (row, index) -> jobRow(row), connection, id).stream().findFirst();
    }

    private Optional<ExternalJobDefinition> findJobByExternalId(UUID connection, String externalId) {
        return jdbc.query("SELECT * FROM external_job_definition WHERE connection_id = ? AND external_id = ? FOR UPDATE",
                (row, index) -> jobRow(row), connection, externalId).stream().findFirst();
    }

    private ExternalJobConnection lockConnection(UUID id) {
        ExternalJobConnection connection = findConnection(id, true)
                .orElseThrow(() -> conflict("EXTERNAL_JOB_CONNECTION_NOT_FOUND", "External job connection was not found."));
        requireActive(connection.active());
        return connection;
    }

    private ExternalJobDefinition lockJob(UUID connectionId, UUID jobId) {
        return findJob(connectionId, jobId, true)
                .orElseThrow(() -> conflict("EXTERNAL_JOB_NOT_FOUND", "External job was not found."));
    }

    private static ExternalJobConnection connectionRow(ResultSet row) throws SQLException {
        return new ExternalJobConnection(row.getObject("id", UUID.class), row.getString("name"), row.getString("url"),
                row.getString("description"), "ACTIVE".equals(row.getString("status")), row.getLong("version"),
                row.getLong("credentials_revision"), diagnostics(row), instant(row, "archived_at"));
    }

    private static ExternalJobDefinition jobRow(ResultSet row) throws SQLException {
        String detected = row.getString("detected_job_type");
        return new ExternalJobDefinition(row.getObject("id", UUID.class), row.getObject("connection_id", UUID.class),
                row.getString("external_id"), row.getString("external_name"), JobType.valueOf(row.getString("job_type")),
                "ACTIVE".equals(row.getString("status")), row.getLong("version"), row.getLong("type_revision"),
                detected == null ? null : JobType.valueOf(detected), diagnostics(row), instant(row, "last_archived_at"));
    }

    private ExternalJobContractRevision revisionRow(ResultSet row) throws SQLException {
        String branch = row.getString("branch");
        return new ExternalJobContractRevision(row.getObject("id", UUID.class), row.getObject("job_definition_id", UUID.class),
                row.getLong("type_revision"), JobType.valueOf(row.getString("job_type")), branch.isEmpty() ? null : branch,
                row.getLong("revision"), snapshots.decode(row.getString("parameter_snapshot")), row.getString("contract_hash"),
                instant(row, "synced_at"));
    }

    private static Diagnostics diagnostics(ResultSet row) throws SQLException {
        String state = row.getString("check_status");
        return new Diagnostics(state == null ? null : CheckResult.Status.valueOf(state),
                row.getString("last_check_error_code"), instant(row, "last_checked_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var time = row.getTimestamp(column);
        return time == null ? null : time.toInstant();
    }

    private static void requireActive(boolean active) {
        if (!active) {
            throw conflict("EXTERNAL_JOB_INACTIVE", "The external job or connection is archived.");
        }
    }

    private static void requireVersion(long actual, long expected) {
        if (actual != expected) {
            throw conflict("VERSION_CONFLICT", "The external job configuration changed.");
        }
    }

    private static void requireNoDependencies(List<Reference> references) {
        if (!references.isEmpty()) {
            throw new Conflict("ACTIVE_DEPENDENCIES", "Active dependencies block archiving.",
                    references.stream().distinct().toList());
        }
    }

    private static Conflict conflict(String code, String message) {
        return new Conflict(code, message, List.of());
    }

    private <T> T tx(Supplier<T> operation) {
        return writes.execute(scope -> {
            jdbc.execute("SET LOCAL lock_timeout = '3s'");
            return operation.get();
        });
    }

    public record JobRegistration(String externalId, String externalName, JobType type, Contract initialContract) {
        public JobRegistration {
            if (externalId == null || externalId.length() > 1024
                    || externalId.getBytes(StandardCharsets.UTF_8).length > 2048
                    || java.util.Arrays.stream(externalId.split("/", -1)).anyMatch(segment -> segment.isBlank()
                    || segment.equals(".") || segment.equals("..") || segment.chars().anyMatch(Character::isISOControl))
                    || externalName == null || externalName.isBlank() || externalName.length() > 1024 || type == null) {
                throw new IllegalArgumentException("A valid Jenkins job path, name and type are required.");
            }
            if ((type == JobType.PIPELINE) != (initialContract != null)) {
                throw new IllegalArgumentException("An initial parameter contract is required for a Pipeline.");
            }
        }
    }

    public static final class Conflict extends RuntimeException {
        private final String code;
        private final List<Reference> dependencies;

        private Conflict(String code, String message, List<Reference> dependencies) {
            super(message);
            this.code = code;
            this.dependencies = dependencies;
        }

        public String code() {
            return code;
        }

        public List<Reference> dependencies() {
            return dependencies;
        }
    }
}
