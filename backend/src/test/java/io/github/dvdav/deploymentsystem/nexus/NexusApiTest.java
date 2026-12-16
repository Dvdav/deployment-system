package io.github.dvdav.deploymentsystem.nexus;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.dvdav.deploymentsystem.integration.DependencyGuard;
import io.github.dvdav.deploymentsystem.security.CredentialKeyCommands;
import io.github.dvdav.deploymentsystem.security.EncryptionService;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NexusApiTest {
    private static final String API = "/api/nexus-connections";
    private static final String SCHEMA = "nexus_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final Map<String, String> TOKEN = Map.of("username", "fixture-user", "passcode", "fixture-pass");
    private static final Map<String, String> REPLACEMENT = Map.of("username", "fixture-user", "passcode", "second-pass");
    private static final AtomicReference<Responder> RESPONDER = new AtomicReference<>();
    private static final AtomicInteger REDIRECT_TARGET = new AtomicInteger();
    private static HttpServer server;
    private static java.util.concurrent.ExecutorService serverWorkers;
    private static PostgreSQLContainer<?> postgres;
    private static Path keys;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource source;
    @Autowired PlatformTransactionManager transactions;
    @Autowired NexusService service;
    @Autowired TestReferences references;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverWorkers = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(serverWorkers);
        server.createContext("/redirect-target", request -> {
            REDIRECT_TARGET.incrementAndGet();
            reply(request, 200, "[]");
        });
        server.createContext("/", request -> RESPONDER.get().respond(request));
        server.start();
        keys = Files.createTempFile("ds-nexus-test-", ".yaml");
        Files.writeString(keys, "active-key-id: old\nkeys:\n  old: " + key(1) + "\n");
        String external = System.getenv("DS_TEST_POSTGRES_URL");
        if (external == null) {
            postgres = new PostgreSQLContainer<>("postgres:17.12");
            postgres.start();
        }
        String jdbcUrl = postgres == null ? external : postgres.getJdbcUrl();
        registry.add("spring.datasource.url", () -> jdbcUrl + (jdbcUrl.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> postgres == null ? System.getenv("DS_TEST_POSTGRES_USER") : postgres.getUsername());
        registry.add("spring.datasource.password", () -> postgres == null ? System.getenv("DS_TEST_POSTGRES_PASSWORD") : postgres.getPassword());
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("DS_ENCRYPTION_KEYS_FILE", () -> keys.toString());
        registry.add("ds.security.nexus.allowed-hosts", () -> "127.0.0.1,localhost");
        registry.add("ds.security.nexus.allow-local-http", () -> true);
        registry.add("ds.nexus.retry-delays", () -> "10ms,20ms");
        registry.add("ds.nexus.response-timeout", () -> "2s");
    }

    @BeforeEach
    void reset() {
        RESPONDER.set(NexusApiTest::standard);
        REDIRECT_TARGET.set(0);
        jdbc.execute("TRUNCATE nexus_operation, nexus_repository, nexus_connection");
        references.values.clear();
    }

    @AfterAll
    void cleanup() throws Exception {
        if (postgres == null) {
            jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        } else {
            postgres.stop();
        }
        if (server != null) {
            server.stop(0);
            serverWorkers.shutdownNow();
        }
        if (keys != null) {
            Files.deleteIfExists(keys);
        }
    }

    @Test
    void managesLifecycleAndReceiptsWithoutExposingTokens() throws Exception {
        UUID operation = UUID.randomUUID();
        var created = mvc.perform(create("Primary", base() + "/", TOKEN).header("X-Operation-Id", operation))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.diagnostics.status").value("SUCCESS"))
                .andExpect(jsonPath("$.version").value("0")).andReturn();
        JsonNode connection = node(created);
        String id = connection.path("id").asText();
        assertThat(connection.path("url").asText()).isEqualTo(base());
        assertThat(created.getResponse().getContentAsString()).doesNotContain("fixture-user", "fixture-pass", "ciphertext", "nonce", "keyId");
        mvc.perform(get(API + "/operations/" + operation)).andExpect(jsonPath("$.resourceId").value(id))
                .andExpect(jsonPath("$.status").value("COMMITTED"));
        UUID unsent = UUID.randomUUID();
        mvc.perform(post(API + "/operations/" + unsent + "/resolve")).andExpect(jsonPath("$.status").value("REJECTED"));
        mvc.perform(create("Reserved", base() + "/new", TOKEN).header("X-Operation-Id", unsent))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("OPERATION_EXISTS"));

        mvc.perform(create("pRiMaRy", base() + "/another", TOKEN)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NEXUS_NAME_EXISTS"));
        mvc.perform(create("Different", base(), TOKEN)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NEXUS_URL_EXISTS"));
        mvc.perform(body(patch(API + "/" + id), Map.of("name", "Primary", "expectedVersion", "0", "url", base())))
                .andExpect(status().isBadRequest());
        String resource = add(id, "release", "RELEASE");
        mvc.perform(addRequest(id, "release", "SNAPSHOT")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NEXUS_REPOSITORY_EXISTS"));
        mvc.perform(addRequest(id, "missing", "RELEASE")).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("NEXUS_REPOSITORY_NOT_VISIBLE"));

        archiveRepository(id, resource);
        assertThat(add(id, "release", "RELEASE")).isEqualTo(resource);
        archiveRepository(id, resource);
        String differentType = add(id, "release", "SNAPSHOT");
        assertThat(differentType).isNotEqualTo(resource);
        var reference = new DependencyGuard.Reference("Artifact source", UUID.randomUUID(), "Build artifacts");
        references.values.put(UUID.fromString(differentType), reference);
        mvc.perform(delete(API + "/" + id + "/repositories/" + differentType)).andExpect(status().isConflict());
        mvc.perform(archive(id, "0", differentType)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.dependencies[0].name").value("Build artifacts"));
        mvc.perform(get(API + "/" + id)).andExpect(jsonPath("$.status").value("ACTIVE"));
        references.values.clear();
        mvc.perform(archive(id, "0", differentType)).andExpect(status().isNoContent());
        mvc.perform(get(API + "/" + id + "/repositories")).andExpect(content().json("[]"));
        mvc.perform(get(API + "/" + id + "/repositories?includeArchived=true"))
                .andExpect(jsonPath("$[0].diagnostics.status").value("SUCCESS")).andExpect(jsonPath("$[1].status").value("INACTIVE"));
        assertThat(node(mvc.perform(create("Primary", base(), TOKEN)).andExpect(status().isCreated()).andReturn())
                .path("id").asText()).isNotEqualTo(id);
    }

    @Test
    void rejectsFailedReplacementAndResetsOnlyActiveRepositoryDiagnosticsOnSuccess() throws Exception {
        String id = createConnection();
        String active = add(id, "release", "RELEASE");
        String archived = add(id, "snapshots", "SNAPSHOT");
        archiveRepository(id, archived);
        byte[] original = jdbc.queryForObject("SELECT ciphertext FROM nexus_connection WHERE id = ?", byte[].class, UUID.fromString(id));
        mvc.perform(edit(id, "0", Map.of("username", "fixture-user", "passcode", "wrong-pass")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("NEXUS_AUTHENTICATION_FAILED"));
        assertThat(jdbc.queryForObject("SELECT ciphertext FROM nexus_connection WHERE id = ?", byte[].class, UUID.fromString(id)))
                .isEqualTo(original);
        mvc.perform(get(API + "/" + id + "/repositories")).andExpect(jsonPath("$[0].diagnostics.status").value("SUCCESS"));
        mvc.perform(edit(id, "0", REPLACEMENT)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value("1"));
        mvc.perform(edit(id, "0", TOKEN)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        mvc.perform(get(API + "/" + id + "/repositories?includeArchived=true"))
                .andExpect(jsonPath("$[0].diagnostics.verificationStatus").value("NOT_VERIFIED"))
                .andExpect(jsonPath("$[1].diagnostics.status").value("SUCCESS"));
        mvc.perform(post(API + "/" + id + "/repositories/" + active + "/check"))
                .andExpect(jsonPath("$.status").value("SUCCESS"));
        mvc.perform(get(API + "/" + id)).andExpect(jsonPath("$.version").value("1"));
    }

    @Test
    void rejectsPublicApiUnapprovedHostsAndRedirectsAndRetriesTransientResponses() throws Exception {
        mvc.perform(create("Wrong host", "https://not-allowed.example", TOKEN)).andExpect(status().isBadRequest());
        mvc.perform(create("Userinfo", base().replace("//", "//user@"), TOKEN)).andExpect(status().isBadRequest());
        mvc.perform(create("Query", base() + "?", TOKEN)).andExpect(status().isBadRequest());
        RESPONDER.set(request -> reply(request, 200, "[]"));
        mvc.perform(create("Public", base(), TOKEN)).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("NEXUS_AUTH_NOT_PROVEN"));
        RESPONDER.set(request -> {
            request.getResponseHeaders().set("Location", base() + "/redirect-target");
            reply(request, 302, "");
        });
        mvc.perform(create("Redirect", base(), TOKEN)).andExpect(status().isUnprocessableEntity());
        assertThat(REDIRECT_TARGET.get()).isZero();

        var attempts = new AtomicInteger();
        RESPONDER.set(request -> {
            if (request.getRequestHeaders().getFirst("Authorization") != null && attempts.incrementAndGet() == 1) {
                request.getResponseHeaders().set("Retry-After", "0");
                reply(request, 429, "");
            } else {
                standard(request);
            }
        });
        String id = createConnection();
        assertThat(attempts.get()).isEqualTo(2);
        RESPONDER.set(request -> reply(request, 503, ""));
        mvc.perform(post(API + "/" + id + "/check")).andExpect(jsonPath("$.status").value("UNREACHABLE"));
        mvc.perform(get(API + "/" + id)).andExpect(jsonPath("$.version").value("0"))
                .andExpect(jsonPath("$.diagnostics.errorCode").value("NEXUS_UNAVAILABLE"));
    }

    @Test
    void lateCheckCannotOverwriteNewerDiagnosticsAndReplacementDiscardsInFlightRegistration() throws Exception {
        String id = createConnection();
        var first = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var authenticated = new AtomicInteger();
        RESPONDER.set(request -> {
            if (request.getRequestHeaders().getFirst("Authorization") != null && authenticated.incrementAndGet() == 1) {
                first.countDown();
                await(release);
                reply(request, 403, "");
            } else {
                standard(request);
            }
        });
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var late = workers.submit(() -> mvc.perform(post(API + "/" + id + "/check"))
                    .andExpect(jsonPath("$.status").value("DEGRADED")));
            try {
                assertThat(first.await(3, TimeUnit.SECONDS)).isTrue();
                mvc.perform(post(API + "/" + id + "/check")).andExpect(jsonPath("$.status").value("SUCCESS"));
            } finally {
                release.countDown();
            }
            late.get(5, TimeUnit.SECONDS);
            mvc.perform(get(API + "/" + id)).andExpect(jsonPath("$.diagnostics.status").value("SUCCESS"));

            var assetsStarted = new CountDownLatch(1);
            var assetsRelease = new CountDownLatch(1);
            RESPONDER.set(request -> {
                if (request.getRequestURI().getPath().endsWith("/assets")) {
                    assetsStarted.countDown();
                    await(assetsRelease);
                }
                standard(request);
            });
            var registration = workers.submit(() -> mvc.perform(addRequest(id, "release", "RELEASE"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT")));
            try {
                assertThat(assetsStarted.await(3, TimeUnit.SECONDS)).isTrue();
                mvc.perform(edit(id, "0", REPLACEMENT)).andExpect(status().isOk());
            } finally {
                assetsRelease.countDown();
            }
            registration.get(5, TimeUnit.SECONDS);
            mvc.perform(get(API + "/" + id + "/repositories")).andExpect(content().json("[]"));
        }
    }

    @Test
    void postgresEnforcesIdentityAndGuardSerializesNewDependenciesWithArchive() throws Exception {
        String id = createConnection();
        String repo = add(id, "release", "RELEASE");
        UUID parent = UUID.fromString(id);
        UUID child = UUID.fromString(repo);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO nexus_repository (id, nexus_connection_id, name, type) VALUES (?, ?, 'release', 'SNAPSHOT')
                """, UUID.randomUUID(), parent)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE nexus_repository SET check_status = 'BROKEN' WHERE id = ?", child))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE nexus_repository SET nexus_connection_id = ? WHERE id = ?", UUID.randomUUID(), child))
                .isInstanceOf(DataIntegrityViolationException.class);

        var lockTaken = new CountDownLatch(1);
        var finishDependency = new CountDownLatch(1);
        var reference = new DependencyGuard.Reference("Profile", UUID.randomUUID(), "New reference");
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var dependency = workers.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(scope -> {
                service.lockActiveRepositoryForDependency(parent, child);
                lockTaken.countDown();
                await(finishDependency);
                references.values.put(child, reference);
            }));
            assertThat(lockTaken.await(3, TimeUnit.SECONDS)).isTrue();
            var archive = workers.submit(() -> mvc.perform(archive(id, "0", repo)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACTIVE_DEPENDENCIES")));
            finishDependency.countDown();
            dependency.get(5, TimeUnit.SECONDS);
            archive.get(5, TimeUnit.SECONDS);
        }
        mvc.perform(get(API + "/" + id + "/repositories")).andExpect(jsonPath("$[0].status").value("ACTIVE"));
    }

    @Test
    void concurrentWritesKeepUniqueRowsAndMissingKeysAffectOnlyOneConnection() throws Exception {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(() -> mvc.perform(create("Primary", base(), TOKEN)).andReturn());
            var second = workers.submit(() -> mvc.perform(create("primary", base(), TOKEN)).andReturn());
            assertThat(List.of(first.get(5, TimeUnit.SECONDS).getResponse().getStatus(),
                    second.get(5, TimeUnit.SECONDS).getResponse().getStatus())).containsExactlyInAnyOrder(201, 409);
        }
        JsonNode primary = node(mvc.perform(get(API)).andReturn()).get(0);
        String id = primary.path("id").asText();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(() -> mvc.perform(addRequest(id, "release", "RELEASE")).andReturn());
            var second = workers.submit(() -> mvc.perform(addRequest(id, "release", "SNAPSHOT")).andReturn());
            assertThat(List.of(first.get(5, TimeUnit.SECONDS).getResponse().getStatus(),
                    second.get(5, TimeUnit.SECONDS).getResponse().getStatus())).containsExactlyInAnyOrder(201, 409);
        }
        String other = node(mvc.perform(create("Secondary", base() + "/second", TOKEN))
                .andExpect(status().isCreated()).andReturn()).path("id").asText();
        jdbc.update("UPDATE nexus_connection SET key_id = 'missing-test-key' WHERE id = ?", UUID.fromString(id));
        mvc.perform(post(API + "/" + id + "/check")).andExpect(jsonPath("$.errorCode").value("CREDENTIALS_UNAVAILABLE"))
                .andExpect(jsonPath("$.status").value("DEGRADED"));
        mvc.perform(post(API + "/" + other + "/check")).andExpect(jsonPath("$.status").value("SUCCESS"));
        mvc.perform(get(API)).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void rotatesActiveAndArchivedRowsWithDryRunResumeAndAnExclusiveLock() throws Exception {
        String active = createConnection();
        String archived = node(mvc.perform(create("Secondary", base() + "/other", TOKEN))
                .andExpect(status().isCreated()).andReturn()).path("id").asText();
        mvc.perform(archive(archived, "0")).andExpect(status().isNoContent());
        Path rotation = Files.createTempFile("ds-rotation-key-", ".yaml");
        try {
            Files.writeString(rotation, "active-key-id: new\nkeys:\n  old: " + key(1) + "\n  new: " + key(2) + "\n");
            var cli = new CredentialKeyCommands(source, jdbc, new EncryptionService(rotation.toString()), transactions);
            assertThat(cli.run(List.of("status"))).isZero();
            assertThat(cli.run(List.of("rotate", "--dry-run"))).isZero();
            assertThat(jdbc.queryForList("SELECT DISTINCT key_id FROM nexus_connection", String.class)).containsExactly("old");
            try (var lock = source.getConnection(); var statement = lock.createStatement()) {
                // Use the same lock identifier as the administrative command.
                statement.execute("SELECT pg_advisory_lock(" + 0x44534e455855534cL + ")");
                assertThat(cli.run(List.of("rotate"))).isEqualTo(1);
                statement.execute("SELECT pg_advisory_unlock_all()");
            }
            byte[] originalNonce = nonce(active);
            byte[] originalCiphertext = jdbc.queryForObject("SELECT ciphertext FROM nexus_connection WHERE id = ?",
                    byte[].class, UUID.fromString(archived));
            jdbc.update("UPDATE nexus_connection SET ciphertext = ? WHERE id = ?", new byte[16], UUID.fromString(archived));
            assertThat(cli.run(List.of("rotate"))).isEqualTo(1);
            assertThat(nonce(active)).isNotEqualTo(originalNonce);
            byte[] rotatedNonce = nonce(active);
            jdbc.update("UPDATE nexus_connection SET ciphertext = ? WHERE id = ?", originalCiphertext, UUID.fromString(archived));
            assertThat(cli.run(List.of("rotate"))).isZero();
            assertThat(nonce(active)).isEqualTo(rotatedNonce);
            assertThat(cli.run(List.of("verify"))).isZero();
            assertThat(jdbc.queryForList("SELECT DISTINCT key_id FROM nexus_connection", String.class)).containsExactly("new");
        } finally {
            Files.deleteIfExists(rotation);
        }
    }

    private byte[] nonce(String id) {
        return jdbc.queryForObject("SELECT nonce FROM nexus_connection WHERE id = ?", byte[].class, UUID.fromString(id));
    }

    private String createConnection() throws Exception {
        return node(mvc.perform(create("Primary", base(), TOKEN)).andExpect(status().isCreated()).andReturn()).path("id").asText();
    }

    private String add(String id, String repository, String type) throws Exception {
        return node(mvc.perform(addRequest(id, repository, type)).andExpect(status().isCreated()).andReturn()).path("id").asText();
    }

    private void archiveRepository(String id, String repo) throws Exception {
        mvc.perform(delete(API + "/" + id + "/repositories/" + repo)).andExpect(status().isNoContent());
    }

    private MockHttpServletRequestBuilder create(String name, String url, Map<String, String> token) throws Exception {
        return body(post(API), Map.of("name", name, "url", url, "token", token));
    }

    private MockHttpServletRequestBuilder addRequest(String id, String repository, String type) throws Exception {
        return body(post(API + "/" + id + "/repositories"), Map.of("name", repository, "type", type));
    }

    private MockHttpServletRequestBuilder edit(String id, String version, Map<String, String> token) throws Exception {
        return body(patch(API + "/" + id), Map.of("name", "Primary", "expectedVersion", version, "token", token));
    }

    private MockHttpServletRequestBuilder archive(String id, String version, String... repositories) throws Exception {
        return body(delete(API + "/" + id), Map.of("expectedVersion", version, "repositoryIds", List.of(repositories)));
    }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder builder, Object value) throws Exception {
        return builder.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(value));
    }

    private JsonNode node(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private static String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static void standard(HttpExchange request) throws IOException {
        String authorization = request.getRequestHeaders().getFirst("Authorization");
        if (!"GET".equals(request.getRequestMethod())) {
            reply(request, 405, "");
        } else if (authorization == null || !List.of(basic("fixture-user:fixture-pass"), basic("fixture-user:second-pass"))
                .contains(authorization)) {
            reply(request, 401, "");
        } else if (request.getRequestURI().getPath().endsWith("/repositories")) {
            reply(request, 200, "[{\"name\":\"release\"},{\"name\":\"snapshots\"}]");
        } else if (request.getRequestURI().getPath().endsWith("/assets")) {
            reply(request, 200, "{\"items\":[],\"continuationToken\":null}");
        } else {
            reply(request, 404, "");
        }
    }

    private static String basic(String value) {
        return "Basic " + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static void reply(HttpExchange request, int status, String value) throws IOException {
        byte[] payload = value.getBytes(StandardCharsets.UTF_8);
        try (request) {
            request.getResponseHeaders().set("Content-Type", "application/json");
            request.sendResponseHeaders(status, payload.length == 0 ? -1 : payload.length);
            if (payload.length > 0) {
                request.getResponseBody().write(payload);
            }
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Test synchronization timed out.");
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        }
    }

    private static String key(int seed) {
        byte[] data = new byte[32];
        Arrays.fill(data, (byte) seed);
        return Base64.getEncoder().encodeToString(data);
    }

    @TestConfiguration
    static class TestDependencies {
        @Bean
        TestReferences testReferences() {
            return new TestReferences();
        }
    }

    static class TestReferences implements DependencyGuard.Lookup {
        final Map<UUID, DependencyGuard.Reference> values = new java.util.concurrent.ConcurrentHashMap<>();

        @Override public List<DependencyGuard.Reference> activeReferences(DependencyGuard.Target target) {
            var reference = values.get(target.id());
            return reference == null ? List.of() : List.of(reference);
        }
    }

    @FunctionalInterface
    private interface Responder {
        void respond(HttpExchange request) throws IOException;
    }
}
