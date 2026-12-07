package io.github.dvdav.deploymentsystem.externaljob;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dvdav.deploymentsystem.integration.DependencyGuard;
import io.github.dvdav.deploymentsystem.security.EncryptionService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static io.github.dvdav.deploymentsystem.externaljob.ExternalJobCatalog.JobRegistration;
import static io.github.dvdav.deploymentsystem.externaljob.ExternalJobContractRevision.Contract;
import static io.github.dvdav.deploymentsystem.externaljob.ExternalJobContractRevision.Parameter;
import static io.github.dvdav.deploymentsystem.externaljob.ExternalJobDefinition.JobType.*;
import static org.assertj.core.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ExternalJobCatalogTest {
    private static final Contract EMPTY = new Contract(List.of());
    private static final String SCHEMA = "external_job_test_" + UUID.randomUUID().toString().replace("-", "");
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final AtomicReference<List<DependencyGuard.Reference>> references = new AtomicReference<>(List.of());
    private PostgreSQLContainer<?> postgres;
    private JdbcTemplate jdbc;
    private ExternalJobCatalog catalog;
    private EncryptionService encryption;

    @BeforeAll
    void startDatabase() throws Exception {
        String url = System.getenv("DS_TEST_POSTGRES_URL");
        String username = System.getenv("DS_TEST_POSTGRES_USER");
        String password = System.getenv("DS_TEST_POSTGRES_PASSWORD");
        if (url == null) {
            postgres = new PostgreSQLContainer<>("postgres:17.12");
            postgres.start();
            url = postgres.getJdbcUrl();
            username = postgres.getUsername();
            password = postgres.getPassword();
        }
        var source = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA,
                username, password);
        Flyway.configure().dataSource(source).defaultSchema(SCHEMA).target("5").load().migrate();
        jdbc = new JdbcTemplate(source);
        jdbc.update("""
                INSERT INTO nexus_connection (id, name, url, ciphertext, nonce, key_id)
                VALUES (?, 'Existing Nexus', 'https://previous.example', ?, ?, 'legacy-test-key')
                """, UUID.randomUUID(), new byte[16], new byte[12]);
        Flyway.configure().dataSource(source).defaultSchema(SCHEMA).load().migrate();
        catalog = new ExternalJobCatalog(jdbc, new DataSourceTransactionManager(source), json,
                new DependencyGuard(List.of(target -> target.kind() == DependencyGuard.Kind.EXTERNAL_JOB_DEFINITION
                        ? references.get() : List.of())));

        var keys = Files.createTempFile("ds-jenkins-test-", ".yaml");
        try {
            byte[] key = new byte[32];
            new java.security.SecureRandom().nextBytes(key);
            Files.writeString(keys, "active-key-id: test\nkeys:\n  test: " + Base64.getEncoder().encodeToString(key) + "\n");
            encryption = new EncryptionService(keys.toString());
        } finally {
            Files.deleteIfExists(keys);
        }
    }

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE external_job_contract_revision, external_job_definition, external_job_connection");
        references.set(List.of());
    }

    @AfterAll
    void stopDatabase() {
        if (postgres != null) {
            postgres.stop();
        } else if (jdbc != null) {
            jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        }
    }

    @Test
    void upgradesTheExistingCatalogWithoutChangingNexusData() {
        assertThat(jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE version IS NOT NULL AND success ORDER BY installed_rank",
                String.class)).containsExactly("1", "2", "3", "4", "5", "6");
        assertThat(jdbc.queryForObject("SELECT key_id FROM nexus_connection WHERE name = 'Existing Nexus'",
                String.class)).isEqualTo("legacy-test-key");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM jenkins_operation", Long.class)).isZero();
    }

    @Test
    void createsConnectionAndJobsAtomicallyAndKeepsCredentialsOutOfSerializedViews() throws Exception {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> create(id, "Build", "https://jenkins.example", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> create(id, "Build", "https://jenkins.example",
                List.of(pipeline("Deploy", EMPTY), new JobRegistration("Deploy", "Deploy", MULTIBRANCH, null))))
                .isInstanceOf(DuplicateKeyException.class);
        assertThat(catalog.connection(id)).isEmpty();

        var connection = create(id, "Build", "HTTPS://JENKINS.EXAMPLE:443/jenkins/",
                List.of(pipeline("DEV/Deploy", EMPTY), pipeline("UAT/Deploy", EMPTY)));
        assertThat(connection.url()).isEqualTo("https://jenkins.example/jenkins");
        assertThat(catalog.jobs(id, false)).extracting(ExternalJobDefinition::externalId)
                .containsExactly("DEV/Deploy", "UAT/Deploy");
        var credentials = catalog.credentials(id).orElseThrow();
        assertThat(new String(encryption.decrypt(credentials.encrypted(), ExternalJobConnection.credentialContext(id)),
                StandardCharsets.UTF_8)).isEqualTo("fixture-username:fixture-api-token");
        assertThat(json.writeValueAsString(connection)).doesNotContain("ciphertext", "encrypted", "nonce", "fixture-");
        assertThat(json.writeValueAsString(credentials)).doesNotContain("ciphertext", "encrypted", "nonce", "fixture-");
        assertThat(catalog.history(catalog.jobs(id, false).getFirst().id()).getFirst().parameters()).isEmpty();
    }

    @Test
    void enforcesActiveConnectionUniquenessAndVersionUnderConcurrentWrites() throws Exception {
        var start = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = workers.submit(() -> compete(start, "CI", "https://jenkins.example"));
            var b = workers.submit(() -> compete(start, "ci", "https://other.example"));
            start.countDown();
            assertThat(List.of(a.get(5, TimeUnit.SECONDS), b.get(5, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        }
        ExternalJobConnection winner = catalog.connections(false).getFirst();
        assertThatThrownBy(() -> create(UUID.randomUUID(), "Different", winner.url().toUpperCase(java.util.Locale.ROOT) + ":443/",
                List.of(pipeline("Deploy", EMPTY)))).isInstanceOf(DuplicateKeyException.class);
        ExternalJobConnection renamed = catalog.updateConnection(winner.id(), 0, "Renamed", "Edited");
        assertThat(renamed.version()).isEqualTo(1);
        assertConflict(() -> catalog.updateConnection(winner.id(), 0, "Late writer", null), "VERSION_CONFLICT");
        assertThat(catalog.connection(winner.id()).orElseThrow().name()).isEqualTo("Renamed");
        catalog.archiveConnection(winner.id(), 1);
        assertThat(catalog.credentials(winner.id())).isEmpty();
        UUID replacement = UUID.randomUUID();
        assertThat(create(replacement, "Renamed", winner.url(), List.of(pipeline("Deploy", EMPTY))).id()).isEqualTo(replacement);
        assertThat(catalog.connections(true)).extracting(ExternalJobConnection::id).containsExactly(replacement, winner.id());
        assertThat(catalog.jobs(winner.id(), true).getFirst().active()).isFalse();
    }

    @Test
    void restoresTheSameJobAcrossTypesAndPreservesPreviousContractsAndArchiveTimestamp() {
        var parent = create(UUID.randomUUID(), "CI", "https://jenkins.example",
                List.of(pipeline("Deploy", EMPTY), pipeline("Validate", EMPTY)));
        var original = catalog.jobs(parent.id(), false).getFirst();
        var oldRevision = catalog.history(original.id()).getFirst();
        catalog.archiveJob(parent.id(), original.id(), 0);
        var archived = catalog.job(parent.id(), original.id()).orElseThrow();
        var multibranch = new JobRegistration("Deploy", "Deploy", MULTIBRANCH, null);
        assertConflict(() -> catalog.registerJenkinsJob(parent.id(), 0, null, multibranch), "RESTORE_CONFIRMATION_REQUIRED");
        var restored = catalog.registerJenkinsJob(parent.id(), 0, archived.version(), multibranch);
        assertThat(restored.id()).isEqualTo(original.id());
        assertThat(restored.type()).isEqualTo(MULTIBRANCH);
        assertThat(restored.typeRevision()).isEqualTo(1);
        assertThat(restored.lastArchivedAt()).isEqualTo(archived.lastArchivedAt()).isNotNull();
        assertThat(catalog.history(original.id())).containsExactly(oldRevision);
        assertConflict(() -> catalog.registerJenkinsJob(parent.id(), 0, null, pipeline("Deploy", EMPTY)), "EXTERNAL_JOB_EXISTS");

        var main = catalog.publishContract(parent.id(), original.id(), restored.version(), 0, "main", null, EMPTY);
        var feature = catalog.publishContract(parent.id(), original.id(), restored.version(), 0, "feature/my-work", null, EMPTY);
        assertThat(main.id()).isNotEqualTo(feature.id());
        assertThat(main.revision()).isEqualTo(1);
        assertThat(feature.revision()).isEqualTo(1);
        assertThatThrownBy(() -> catalog.publishContract(parent.id(), original.id(), restored.version(), 0, null, null, EMPTY))
                .isInstanceOf(IllegalArgumentException.class);

        var changed = catalog.confirmJenkinsJobType(parent.id(), original.id(), restored.version(), 0, pipeline("Deploy", EMPTY));
        assertThat(changed.id()).isEqualTo(original.id());
        assertThat(changed.typeRevision()).isEqualTo(2);
        assertThat(catalog.history(original.id())).hasSize(4);
        assertConflict(() -> catalog.publishContract(parent.id(), original.id(), restored.version(), 0, "main", null, EMPTY),
                "VERSION_CONFLICT");
    }

    @Test
    void canonicalizesContractMetadataRedactsSensitiveValuesAndSerializesConcurrentSync() throws Exception {
        var parent = create(UUID.randomUUID(), "CI", "https://jenkins.example",
                List.of(new JobRegistration("Deploy", "Deploy", MULTIBRANCH, null)));
        var job = catalog.jobs(parent.id(), false).getFirst();
        var protectedParameter = new Parameter("ACCESS", "PasswordParameterDefinition", true,
                json.readTree("\"do-not-persist\""), List.of("do-not-persist"), "do-not-persist", false);
        var unordered = new Parameter("SETTINGS", "JSON", null, json.readTree("{\"b\":1,\"a\":2}"), null, null, false);
        var contract = new Contract(List.of(unordered, protectedParameter));
        var equivalent = new Contract(List.of(protectedParameter,
                new Parameter("SETTINGS", "JSON", null, json.readTree("{\"a\":2,\"b\":1}"), null, null, false)));

        UUID first;
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = workers.submit(() -> catalog.publishContract(parent.id(), job.id(), 0, 0, "main", null, contract));
            var b = workers.submit(() -> catalog.publishContract(parent.id(), job.id(), 0, 0, "main", null, equivalent));
            first = a.get(5, TimeUnit.SECONDS).id();
            assertThat(b.get(5, TimeUnit.SECONDS).id()).isEqualTo(first);
        }
        assertThat(catalog.history(job.id())).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT parameter_snapshot::text FROM external_job_contract_revision WHERE id = ?",
                String.class, first)).doesNotContain("do-not-persist");
        assertThat(catalog.currentContract(parent.id(), job.id(), "main").orElseThrow().id()).isEqualTo(first);
        assertConflict(() -> catalog.publishContract(parent.id(), job.id(), 0, 0, "main", null, EMPTY),
                "CONTRACT_REVISION_CONFLICT");
        var second = catalog.publishContract(parent.id(), job.id(), 0, 0, "main", first, EMPTY);
        assertThat(second.revision()).isEqualTo(2);
        var reverted = catalog.publishContract(parent.id(), job.id(), 0, 0, "main", second.id(), equivalent);
        assertThat(reverted.revision()).isEqualTo(3);
        assertThat(reverted.id()).isNotEqualTo(first);
        assertThat(catalog.job(parent.id(), job.id()).orElseThrow().version()).isZero();
    }

    @Test
    void blocksArchivingTheLastJobAndRollsBackCascadeWhenAChildHasDependencies() {
        var connection = create(UUID.randomUUID(), "CI", "https://jenkins.example", List.of(pipeline("Deploy", EMPTY)));
        var job = catalog.jobs(connection.id(), false).getFirst();
        assertConflict(() -> catalog.archiveJob(connection.id(), job.id(), 0), "LAST_ACTIVE_JOB");
        var reference = new DependencyGuard.Reference("Action profile", UUID.randomUUID(), "Start DEV");
        references.set(List.of(reference));
        assertThatThrownBy(() -> catalog.archiveConnection(connection.id(), 0))
                .isInstanceOfSatisfying(ExternalJobCatalog.Conflict.class, error -> {
                    assertThat(error.code()).isEqualTo("ACTIVE_DEPENDENCIES");
                    assertThat(error.dependencies()).containsExactly(reference);
                });
        assertThat(catalog.connection(connection.id()).orElseThrow().active()).isTrue();
        assertThat(catalog.job(connection.id(), job.id()).orElseThrow().active()).isTrue();
        references.set(List.of());
        catalog.archiveConnection(connection.id(), 0);
        assertThat(catalog.history(job.id())).hasSize(1);
    }

    private boolean compete(CountDownLatch start, String name, String url) throws Exception {
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent test did not start.");
        }
        try {
            create(UUID.randomUUID(), name, url, List.of(pipeline("Deploy", EMPTY)));
            return true;
        } catch (DuplicateKeyException ignored) {
            return false;
        }
    }

    private ExternalJobConnection create(UUID id, String name, String url, List<JobRegistration> registrations) {
        byte[] raw = "fixture-username:fixture-api-token".getBytes(StandardCharsets.UTF_8);
        var encrypted = encryption.encrypt(raw, ExternalJobConnection.credentialContext(id));
        return catalog.createJenkinsConnection(id, name, url, null, encrypted, registrations);
    }

    private static JobRegistration pipeline(String path, Contract contract) {
        return new JobRegistration(path, path.substring(path.lastIndexOf('/') + 1), PIPELINE, contract);
    }

    private static void assertConflict(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ExternalJobCatalog.Conflict.class,
                error -> assertThat(error.code()).isEqualTo(code));
    }
}
