package io.github.dvdav.deploymentsystem.jenkins;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobCatalog;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobCatalog.CheckTicket;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobCatalog.JobRegistration;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobConnection;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobContractRevision;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobDefinition;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobDefinition.JobType;
import io.github.dvdav.deploymentsystem.integration.CheckResult;
import io.github.dvdav.deploymentsystem.security.EncryptionService;
import io.github.dvdav.deploymentsystem.security.EncryptionService.Payload;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class JenkinsService {
    private final ExternalJobCatalog catalog;
    private final JenkinsClient client;
    private final EncryptionService encryption;
    private final JenkinsWrites writes;

    JenkinsService(ExternalJobCatalog catalog, JenkinsClient client, EncryptionService encryption, JenkinsWrites writes) {
        this.catalog = catalog;
        this.client = client;
        this.encryption = encryption;
        this.writes = writes;
    }

    List<ExternalJobConnection> connections(boolean archived) {
        return catalog.connections(archived);
    }

    ExternalJobConnection connection(UUID id) {
        return catalog.connection(id).orElseThrow(() -> missing("JENKINS_CONNECTION_NOT_FOUND", "Jenkins connection was not found."));
    }

    List<JobView> jobs(UUID id, boolean archived) {
        connection(id);
        var list = catalog.jobs(id, archived);
        var suffixes = new HashMap<String, Integer>();
        for (var job : list) {
            if (job.active()) {
                names(job).forEach(name -> suffixes.merge(name, 1, Integer::sum));
            }
        }
        return list.stream().map(job -> {
            List<String> candidates = names(job);
            String display = candidates.stream().filter(name -> suffixes.getOrDefault(name, 0) <= 1)
                    .findFirst().orElse(candidates.getLast());
            return new JobView(job, display);
        }).sorted(java.util.Comparator.comparing((JobView job) -> !job.job().active())
                .thenComparing(JobView::displayName, String.CASE_INSENSITIVE_ORDER).thenComparing(job -> job.job().externalId())).toList();
    }

    private static List<String> names(ExternalJobDefinition job) {
        String[] parts = job.externalId().split("/");
        var candidates = new ArrayList<String>(parts.length);
        String suffix = job.externalName();
        candidates.add(suffix);
        for (int position = parts.length - 2; position >= 0; position--) {
            suffix = parts[position] + "/" + suffix;
            candidates.add(suffix);
        }
        return candidates;
    }

    ExternalJobConnection create(UUID operation, String name, String rawUrl, String description, Token token, List<String> paths) {
        return writes.track(operation, () -> {
            UUID id = UUID.randomUUID();
            String label = name(name);
            String notes = description(description);
            URI url = url(rawUrl);
            if (paths == null || paths.isEmpty() || paths.size() > 25) {
                throw JenkinsProblem.invalid("Enter between one and 25 Jenkins job paths.");
            }
            List<String> canonicalPaths = paths.stream().map(JenkinsClient::fullPath).distinct().toList();
            if (canonicalPaths.size() != paths.size()) {
                throw JenkinsProblem.invalid("Each job path must be unique.");
            }
            return withNewCredentials(id, url, token, (inspection, encrypted) -> {
                List<JobRegistration> registrations = canonicalPaths.stream().map(path -> registration(inspection, path)).toList();
                return writes.commit(operation, () -> catalog.createJenkinsConnection(id, label, url.toASCIIString(),
                        notes, encrypted, registrations), ExternalJobConnection::id);
            });
        });
    }

    ExternalJobConnection edit(UUID operation, UUID id, long version, String name, String description, Token token) {
        return writes.track(operation, () -> {
            String label = name(name);
            String notes = description(description);
            var connection = active(id);
            if (connection.version() != version) {
                throw new JenkinsProblem(HttpStatus.CONFLICT, "VERSION_CONFLICT", "The Jenkins connection changed. Review the current configuration.");
            }
            if (token == null) {
                return writes.commit(operation, () -> catalog.updateConnection(id, version, label, notes), ExternalJobConnection::id);
            }
            return withNewCredentials(id, URI.create(connection.url()), token, (inspection, encrypted) ->
                    writes.commit(operation, () -> catalog.replaceCredentials(id, version, label, notes, encrypted), ExternalJobConnection::id));
        });
    }

    ExternalJobDefinition addJob(UUID operation, UUID id, String path, Confirmation confirmed) {
        return writes.track(operation, () -> {
            String canonical = JenkinsClient.fullPath(path);
            var connection = stored(id);
            var prior = catalog.jobByPath(id, canonical).orElse(null);
            if (prior != null && prior.active()) {
                throw new JenkinsProblem(HttpStatus.CONFLICT, "EXTERNAL_JOB_EXISTS", "An active job already uses this path.");
            }
            JobRegistration checked = inspect(connection, inspection -> registration(inspection, canonical));
            if (prior != null) {
                Confirmation expected = new Confirmation(prior.id(), prior.version(), prior.type(), checked.type());
                if (!expected.equals(confirmed)) {
                    throw new JenkinsProblem(HttpStatus.CONFLICT, "RESTORE_CONFIRMATION_REQUIRED",
                            "Confirm restoring the archived Jenkins job.", expected);
                }
            } else if (confirmed != null) {
                throw new JenkinsProblem(HttpStatus.CONFLICT, "VERSION_CONFLICT", "The archived job changed. Refresh the job list.");
            }
            return writes.commit(operation, () -> catalog.registerJenkinsJob(id, connection.connection().credentialsRevision(),
                    prior == null ? null : prior.version(), checked), ExternalJobDefinition::id);
        });
    }

    ExternalJobDefinition changeType(UUID operation, UUID id, UUID jobId, Confirmation confirmed) {
        return writes.track(operation, () -> {
            var connection = stored(id);
            var current = job(id, jobId);
            if (!current.active()) {
                throw new JenkinsProblem(HttpStatus.CONFLICT, "EXTERNAL_JOB_INACTIVE", "The job is archived.");
            }
            JobRegistration registered = inspect(connection, inspection -> registration(inspection, current.externalId()));
            if (current.type() == registered.type()) {
                throw new JenkinsProblem(HttpStatus.CONFLICT, "VERSION_CONFLICT", "Jenkins reports the currently registered type.");
            }
            Confirmation expected = new Confirmation(current.id(), current.version(), current.type(), registered.type());
            if (!expected.equals(confirmed)) {
                throw new JenkinsProblem(HttpStatus.CONFLICT, "TYPE_CONFIRMATION_REQUIRED", "Confirm the current Jenkins job type change.", expected);
            }
            return writes.commit(operation, () -> catalog.confirmJenkinsJobType(id, jobId, current.version(),
                    connection.connection().credentialsRevision(), registered), ExternalJobDefinition::id);
        });
    }

    void archiveConnection(UUID operation, UUID id, long version, Set<UUID> jobs) {
        if (jobs == null) {
            throw JenkinsProblem.invalid("Confirm the list of jobs that will be archived.");
        }
        writes.track(operation, () -> writes.commit(operation, () -> {
            catalog.archiveConnection(id, version, jobs);
            return id;
        }, Function.identity()));
    }

    void archiveJob(UUID operation, UUID id, UUID job, long version) {
        writes.track(operation, () -> writes.commit(operation, () -> {
            catalog.archiveJob(id, job, version);
            return job;
        }, Function.identity()));
    }

    JenkinsWrites.Receipt resolve(UUID id) {
        return writes.resolve(id);
    }

    CheckResult check(UUID id, UUID jobId) {
        CheckTicket ticket = catalog.beginCheck(id, jobId);
        try {
            JobType actual = using(ticket.connection(), inspection -> {
                if (ticket.job() == null) {
                    inspection.verifyController();
                    return null;
                }
                inspection.verify();
                return inspection.job(ticket.job().externalId(), false).type();
            });
            CheckResult result = JenkinsClient.success();
            catalog.finishCheck(ticket, result, actual);
            return result;
        } catch (JenkinsClient.RemoteFailure failure) {
            catalog.finishCheck(ticket, failure.result(), null);
            return failure.result();
        }
    }

    SyncResult sync(UUID id, UUID jobId) {
        return synchronize(id, jobId, null);
    }

    // Future ActionProfile callers can explicitly synchronize a selected branch.
    public SyncResult synchronizeBranch(UUID id, UUID jobId, String branch) {
        if (branch == null || branch.isBlank() || branch.length() > 512 || branch.chars().anyMatch(Character::isISOControl)) {
            throw JenkinsProblem.invalid("Enter a valid Jenkins branch name.");
        }
        return synchronize(id, jobId, branch);
    }

    private SyncResult synchronize(UUID id, UUID jobId, String selectedBranch) {
        CheckTicket ticket = catalog.beginCheck(id, jobId);
        try {
            return using(ticket.connection(), inspection -> {
                var job = ticket.job();
                JobType actual;
                try {
                    inspection.verify();
                    actual = inspection.job(job.externalId(), false).type();
                } catch (JenkinsClient.RemoteFailure failure) {
                    catalog.finishCheck(ticket, failure.result(), null);
                    throw failure;
                }
                if (!catalog.finishCheck(ticket, JenkinsClient.success(), actual)) {
                    throw new JenkinsProblem(HttpStatus.CONFLICT, "VERSION_CONFLICT", "The Jenkins job changed during synchronization.");
                }
                if (actual != job.type()) {
                    throw new JenkinsProblem(HttpStatus.CONFLICT, "EXTERNAL_JOB_TYPE_CHANGED", "Confirm the job type change before synchronizing.");
                }
                if (job.type() == JobType.PIPELINE) {
                    if (selectedBranch != null) {
                        throw JenkinsProblem.invalid("Pipeline contracts do not have a branch.");
                    }
                    var previous = catalog.currentContract(id, job.id(), null).orElse(null);
                    JenkinsClient.Metadata metadata = inspection.job(job.externalId(), true);
                    if (metadata.type() != job.type()) {
                        catalog.finishCheck(ticket, JenkinsClient.success(), metadata.type());
                        throw new JenkinsProblem(HttpStatus.CONFLICT, "EXTERNAL_JOB_TYPE_CHANGED", "Confirm the job type change before synchronizing.");
                    }
                    return new SyncResult(List.of(publish(ticket, null, metadata, previous)));
                }
                List<String> branches = selectedBranch == null ? catalog.synchronizedBranches(job) : List.of(selectedBranch);
                var results = new ArrayList<SyncScope>();
                for (String branch : branches) {
                    var previous = catalog.currentContract(id, job.id(), branch).orElse(null);
                    try {
                        results.add(publish(ticket, branch, inspection.branch(job.externalId(), branch), previous));
                    } catch (JenkinsClient.RemoteFailure failure) {
                        results.add(new SyncScope(branch, false, previous == null ? null : previous.revision(),
                                failure.result().errorCode(), failure.result().message()));
                    }
                }
                return new SyncResult(results);
            });
        } catch (JenkinsClient.RemoteFailure failure) {
            if ("CREDENTIALS_UNAVAILABLE".equals(failure.result().errorCode())) {
                catalog.finishCheck(ticket, failure.result(), null);
            }
            throw remote(failure);
        }
    }

    private SyncScope publish(CheckTicket ticket, String branch, JenkinsClient.Metadata metadata, ExternalJobContractRevision previous) {
        var revision = catalog.publishVerifiedContract(ticket, branch, previous == null ? null : previous.id(), metadata.contract());
        boolean changed = previous == null || !previous.id().equals(revision.id());
        return new SyncScope(branch, changed, revision.revision(), null, changed ? "Parameter contract updated." : "Parameter contract unchanged.");
    }

    private JobRegistration registration(JenkinsClient.Inspection inspection, String path) {
        var metadata = inspection.job(path, true);
        return new JobRegistration(path, metadata.name(), metadata.type(), metadata.contract());
    }

    private ExternalJobConnection.Credentials stored(UUID id) {
        active(id);
        return catalog.credentials(id).orElseThrow(() -> missing("JENKINS_CONNECTION_NOT_FOUND", "Jenkins connection was not found."));
    }

    private ExternalJobDefinition job(UUID id, UUID jobId) {
        return catalog.job(id, jobId).orElseThrow(() -> missing("JENKINS_JOB_NOT_FOUND", "Registered Jenkins job was not found."));
    }

    private ExternalJobConnection active(UUID id) {
        var connection = connection(id);
        if (!connection.active()) {
            throw new JenkinsProblem(HttpStatus.CONFLICT, "EXTERNAL_JOB_INACTIVE", "The Jenkins connection is archived.");
        }
        return connection;
    }

    private <T> T inspect(ExternalJobConnection.Credentials connection, Function<JenkinsClient.Inspection, T> action) {
        try {
            return using(connection, inspection -> {
                inspection.verify();
                return action.apply(inspection);
            });
        } catch (JenkinsClient.RemoteFailure failure) {
            throw remote(failure);
        }
    }

    private <T> T using(ExternalJobConnection.Credentials connection, Function<JenkinsClient.Inspection, T> action) {
        try {
            byte[] raw = encryption.decrypt(connection.encrypted(), ExternalJobConnection.credentialContext(connection.connection().id()));
            try {
                var credentials = JenkinsClient.Credentials.from(URI.create(connection.connection().url()), raw);
                return action.apply(client.open(credentials));
            } finally {
                Arrays.fill(raw, (byte) 0);
            }
        } catch (EncryptionService.Unavailable ignored) {
            throw JenkinsClient.failure("CREDENTIALS_UNAVAILABLE");
        }
    }

    private <T> T withNewCredentials(UUID id, URI url, Token token, VerifiedWrite<T> action) {
        if (token == null) {
            throw JenkinsProblem.invalid("Enter a Jenkins username and API token.");
        }
        byte[] raw = token.bytes();
        try {
            var encrypted = encryption.encrypt(raw, ExternalJobConnection.credentialContext(id));
            var inspection = client.open(JenkinsClient.Credentials.from(url, raw));
            inspection.verifyController();
            return action.apply(inspection, encrypted);
        } catch (EncryptionService.Unavailable ignored) {
            throw new JenkinsProblem(HttpStatus.SERVICE_UNAVAILABLE, "ENCRYPTION_KEY_UNAVAILABLE", "The active encryption key is unavailable.");
        } catch (JenkinsClient.RemoteFailure failure) {
            throw remote(failure);
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    private URI url(String value) {
        try {
            var url = client.checkedUrl(value);
            if (url.toASCIIString().length() > 2048) {
                throw new IllegalArgumentException();
            }
            return url;
        } catch (IllegalArgumentException ignored) {
            throw JenkinsProblem.invalid("Use an allowed Jenkins HTTPS URL without credentials, query, or fragment.");
        }
    }

    private static String name(String value) {
        if (value == null || value.isBlank() || value.strip().length() > 150 || value.chars().anyMatch(Character::isISOControl)) {
            throw JenkinsProblem.invalid("Enter a connection name of up to 150 characters.");
        }
        return value.strip();
    }

    private static String description(String value) {
        if (value != null && (value.strip().length() > 2000 || value.indexOf(0) >= 0)) {
            throw JenkinsProblem.invalid("Enter a description of up to 2000 characters.");
        }
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static JenkinsProblem missing(String code, String message) {
        return new JenkinsProblem(HttpStatus.NOT_FOUND, code, message);
    }

    private static JenkinsProblem remote(JenkinsClient.RemoteFailure failure) {
        var result = failure.result();
        var unavailable = result.status() == CheckResult.Status.UNREACHABLE
                || Set.of("CREDENTIALS_UNAVAILABLE", "JENKINS_THROTTLED").contains(result.errorCode());
        return new JenkinsProblem(unavailable ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.UNPROCESSABLE_ENTITY,
                result.errorCode(), result.message());
    }

    record Token(String username, String apiToken) {
        byte[] bytes() {
            if (invalid(username) || invalid(apiToken) || username.contains(":")) {
                throw JenkinsProblem.invalid("Enter a Jenkins username without colons and a valid API token.");
            }
            return (username + ":" + apiToken).getBytes(StandardCharsets.UTF_8);
        }

        private static boolean invalid(String value) {
            return value == null || value.isBlank() || value.length() > 4096 || value.chars().anyMatch(Character::isISOControl);
        }

        @Override public String toString() {
            return "Jenkins token [redacted]";
        }
    }

    record Confirmation(UUID jobId, @JsonSerialize(using = ToStringSerializer.class) long version, JobType previousType, JobType detectedType) {}
    record JobView(ExternalJobDefinition job, String displayName) {}
    public record SyncScope(String branch, boolean changed, Long revision, String errorCode, String message) {}
    public record SyncResult(List<SyncScope> scopes) {}

    private interface VerifiedWrite<T> {
        T apply(JenkinsClient.Inspection inspection, Payload payload);
    }
}
