package io.github.dvdav.deploymentsystem.jenkins;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobCatalog;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobConnection;
import io.github.dvdav.deploymentsystem.security.EncryptionService;
import io.github.dvdav.deploymentsystem.security.CredentialKeyCommands;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import javax.sql.DataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JenkinsApiTest {
    private static final String API = "/api/jenkins-connections";
    private static final String SCHEMA = "jenkins_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PIPELINE = "org.jenkinsci.plugins.workflow.job.WorkflowJob";
    private static final String MULTIBRANCH = "org.jenkinsci.plugins.workflow.multibranch.WorkflowMultiBranchProject";
    private static final String FIRST = "first-test-token";
    private static final String SECOND = "second-test-token";
    private static final String BASIC_FIRST = basic(FIRST);
    private static final String BASIC_SECOND = basic(SECOND);
    private static final Map<String, JobMetadata> JOBS = new ConcurrentHashMap<>();
    private static final List<String> REQUESTS = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final AtomicReference<Interception> INTERCEPTION = new AtomicReference<>();
    private static final AtomicBoolean ANONYMOUS_AUTHENTICATED = new AtomicBoolean();
    private static final String PARAMS = """
            [{"_class":"hudson.model.ParametersDefinitionProperty","parameterDefinitions":[
                {"type":"StringParameterDefinition","name":"MODULE","defaultParameterValue":{"value":"api"}},
                {"type":"PasswordParameterDefinition","name":"PASSWORD","defaultParameterValue":{"value":"redact-fixture"}}]}]
            """;

    private static PostgreSQLContainer<?> postgres;
    private static HttpServer server;
    private static ExecutorService workers;
    private static Path keys;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ExternalJobCatalog catalog;
    @Autowired JenkinsService jenkins;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource source;
    @Autowired PlatformTransactionManager transactions;
    @Autowired CredentialKeyCommands keyCommands;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        workers = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(workers);
        server.createContext("/", JenkinsApiTest::respond);
        server.start();
        keys = Files.createTempFile("jenkins-test-keys-", ".yaml");
        byte[] active = new byte[32];
        new java.security.SecureRandom().nextBytes(active);
        Files.writeString(keys, "active-key-id: test\nkeys:\n  test: " + Base64.getEncoder().encodeToString(active) + "\n");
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
        registry.add("ds.security.jenkins.allowed-hosts", () -> "127.0.0.1");
        registry.add("ds.security.jenkins.allow-local-http", () -> true);
        registry.add("ds.jenkins.retry-delays", () -> "10ms,20ms");
        registry.add("ds.jenkins.response-timeout", () -> "2s");
    }

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE jenkins_operation, external_job_contract_revision, external_job_definition, external_job_connection");
        JOBS.clear();
        REQUESTS.clear();
        INTERCEPTION.set(null);
        ANONYMOUS_AUTHENTICATED.set(false);
        JOBS.put("Team A/Deploy", new JobMetadata(PIPELINE, PARAMS));
        JOBS.put("Team B/Deploy", new JobMetadata(PIPELINE, "[]"));
        JOBS.put("Services", new JobMetadata(MULTIBRANCH, null));
    }

    @AfterAll
    void cleanup() throws Exception {
        try {
            if (postgres != null) {
                postgres.stop();
            } else if (jdbc != null) {
                jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
            }
        } finally {
            if (server != null) {
                server.stop(0);
                workers.shutdownNow();
            }
            if (keys != null) {
                Files.deleteIfExists(keys);
            }
        }
    }

    @Test
    void verifiesRealAuthenticationContractAndKeepsRegistrationAtomic() throws Exception {
        mvc.perform(create(FIRST, List.of())).andExpect(status().isBadRequest());
        mvc.perform(create("wrong", List.of("Team A/Deploy"))).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("JENKINS_AUTHENTICATION_FAILED"));
        ANONYMOUS_AUTHENTICATED.set(true);
        mvc.perform(create(FIRST, List.of("Team A/Deploy"))).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("JENKINS_AUTH_NOT_PROVEN"));
        ANONYMOUS_AUTHENTICATED.set(false);
        mvc.perform(create(FIRST, List.of("Team A/Deploy", "missing"))).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("JENKINS_JOB_NOT_FOUND"));
        JOBS.put("Broken", new JobMetadata(PIPELINE, null));
        mvc.perform(create(FIRST, List.of("Broken"))).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("JENKINS_CONTRACT_UNAVAILABLE"));
        mvc.perform(get(API)).andExpect(content().json("[]"));

        UUID operation = UUID.randomUUID();
        var result = mvc.perform(create(FIRST, List.of("Team A/Deploy", "Team B/Deploy", "Services"))
                        .header("X-Operation-Id", operation)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.diagnostics.status").value("SUCCESS")).andReturn().getResponse().getContentAsString();
        assertThat(result).doesNotContain("ciphertext", "keyId", "nonce", FIRST, "fixture-user");
        String id = json.readTree(result).path("id").asText();
        mvc.perform(post(API + "/operations/" + operation + "/resolve")).andExpect(jsonPath("$.status").value("COMMITTED"))
                .andExpect(jsonPath("$.resourceId").value(id));
        UUID notStarted = UUID.randomUUID();
        mvc.perform(post(API + "/operations/" + notStarted + "/resolve")).andExpect(jsonPath("$.status").value("REJECTED"));
        mvc.perform(create(FIRST, List.of("Team A/Deploy")).header("X-Operation-Id", notStarted))
                .andExpect(jsonPath("$.code").value("OPERATION_EXISTS"));
        var jobs = rows(id);
        assertThat(jobs.get(0).path("displayName").asText()).isEqualTo("Services");
        assertThat(jobs.get(1).path("displayName").asText()).isEqualTo("Team A/Deploy");
        var first = catalog.history(jobId(jobs.get(1)));
        assertThat(first.getFirst().parameters()).extracting(io.github.dvdav.deploymentsystem.externaljob.ExternalJobContractRevision.Parameter::name).containsExactly("MODULE", "PASSWORD");
        assertThat(json.writeValueAsString(first)).doesNotContain("redact-fixture");
        assertThat(catalog.history(jobId(jobs.get(2))).getFirst().parameters()).isEmpty();
        assertThat(catalog.history(jobId(jobs.get(0)))).isEmpty();
        assertThat(REQUESTS).noneMatch(path -> path.contains("/job/Services/job/"));
    }

    @Test
    void detectsMissingAndChangedJobsAndRestoresUuidAcrossTypes() throws Exception {
        String id = created("Team A/Deploy", "Team B/Deploy");
        String path = API + "/" + id;
        String job = rows(id).get(0).path("job").path("id").asText();
        String other = rows(id).get(1).path("job").path("id").asText();

        JOBS.remove("Team A/Deploy");
        mvc.perform(post(path + "/jobs/" + job + "/check")).andExpect(jsonPath("$.status").value("DEGRADED"))
                .andExpect(jsonPath("$.errorCode").value("JENKINS_JOB_NOT_FOUND"));
        mvc.perform(get(path)).andExpect(jsonPath("$.diagnostics.status").value("SUCCESS"));
        assertThat(rows(id).get(0).path("job").path("active").asBoolean()).isTrue();

        JOBS.put("Team A/Deploy", new JobMetadata(MULTIBRANCH, null));
        mvc.perform(post(path + "/jobs/" + job + "/check")).andExpect(jsonPath("$.status").value("SUCCESS"));
        assertThat(rows(id).get(0).path("job").path("detectedType").asText()).isEqualTo("MULTIBRANCH");
        assertThat(rows(id).get(0).path("job").path("type").asText()).isEqualTo("PIPELINE");
        JsonNode confirmation = node(mvc.perform(body(post(path + "/jobs/" + job + "/confirm-type"), Map.of()))
                .andExpect(status().isConflict())).path("confirmation");
        mvc.perform(body(post(path + "/jobs/" + job + "/confirm-type"), confirmation)).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(job)).andExpect(jsonPath("$.type").value("MULTIBRANCH"));
        mvc.perform(body(delete(path + "/jobs/" + job), Map.of("expectedVersion", "1"))).andExpect(status().isNoContent());
        mvc.perform(body(delete(path + "/jobs/" + other), Map.of("expectedVersion", "0"))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_ACTIVE_JOB"));
        assertThat(rows(id).get(0).path("displayName").asText()).isEqualTo("Deploy");

        JOBS.put("Team A/Deploy", new JobMetadata(PIPELINE, PARAMS));
        JsonNode restore = node(mvc.perform(body(post(path + "/jobs"), Map.of("fullPath", "Team A/Deploy")))
                .andExpect(status().isConflict())).path("confirmation");
        assertThat(restore.path("previousType").asText()).isEqualTo("MULTIBRANCH");
        assertThat(restore.path("detectedType").asText()).isEqualTo("PIPELINE");
        mvc.perform(body(post(path + "/jobs"), Map.of("fullPath", "Team A/Deploy", "confirmation", restore)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(job));
        assertThat(catalog.history(UUID.fromString(job))).hasSize(2);
        mvc.perform(body(delete(path), Map.of("expectedVersion", "0", "jobIds", List.of(job))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("JOB_LIST_CHANGED"));
        mvc.perform(body(delete(path), Map.of("expectedVersion", "0", "jobIds", List.of(job, other)))).andExpect(status().isNoContent());
        mvc.perform(get(path + "/jobs")).andExpect(content().json("[]"));
        mvc.perform(get(path + "/jobs?includeArchived=true")).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void synchronizesOnlyKnownBranchesAndKeepsLastSuccessOnCheckFailures() throws Exception {
        String id = created("Team A/Deploy", "Services");
        var jobs = rows(id);
        UUID multi = jobForPath(jobs, "Services");
        UUID pipeline = jobForPath(jobs, "Team A/Deploy");
        String sync = API + "/" + id + "/jobs/";
        mvc.perform(post(sync + multi + "/sync")).andExpect(jsonPath("$.scopes.length()").value(0));
        assertThat(REQUESTS).noneMatch(path -> path.contains("/job/Services/job/"));
        mvc.perform(post(sync + pipeline + "/sync")).andExpect(jsonPath("$.scopes[0].changed").value(false));
        JOBS.put("Team A/Deploy", new JobMetadata(PIPELINE, PARAMS.replace("\"api\"", "\"gateway\"")));
        mvc.perform(post(sync + pipeline + "/sync")).andExpect(jsonPath("$.scopes[0].revision").value(2));
        JOBS.put("Team A/Deploy", new JobMetadata(PIPELINE, null));
        mvc.perform(post(sync + pipeline + "/sync")).andExpect(status().isUnprocessableEntity());
        assertThat(catalog.history(pipeline)).hasSize(2);

        JOBS.put("Services/feature%2Fsetup", new JobMetadata(PIPELINE, PARAMS));
        JOBS.put("Services/other", new JobMetadata(PIPELINE, "[]"));
        var branchSync = jenkins.synchronizeBranch(UUID.fromString(id), multi, "feature/setup");
        assertThat(branchSync.scopes().getFirst().changed()).isTrue();
        REQUESTS.clear();
        mvc.perform(post(sync + multi + "/sync")).andExpect(jsonPath("$.scopes[0].branch").value("feature/setup"));
        assertThat(REQUESTS).anyMatch(path -> path.contains("feature%252Fsetup")).noneMatch(path -> path.contains("/job/other/"));
        JOBS.remove("Services/feature%2Fsetup");
        mvc.perform(post(sync + multi + "/sync")).andExpect(jsonPath("$.scopes[0].errorCode").value("JENKINS_JOB_NOT_FOUND"));
        assertThat(catalog.history(multi)).hasSize(1);
    }

    @Test
    void replacementKeepsOldStateOnFailureAndDiscardsAnInFlightCheckOnSuccess() throws Exception {
        String id = created("Team A/Deploy");
        String job = rows(id).get(0).path("job").path("id").asText();
        String path = API + "/" + id;
        mvc.perform(body(patch(path), Map.of("name", "CI", "expectedVersion", "0", "token", token("bad"))))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(get(path)).andExpect(jsonPath("$.version").value("0"));
        assertThat(rows(id).get(0).path("job").path("diagnostics").path("status").asText()).isEqualTo("SUCCESS");

        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        INTERCEPTION.set((request, authorization) -> {
            if (BASIC_FIRST.equals(authorization) && request.getRequestURI().getPath().endsWith("/job/Deploy/api/json")) {
                started.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IOException("Fixture timeout.");
                    }
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IOException(error);
                }
                reply(request, 404, "");
                return true;
            }
            return false;
        });
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = executor.submit(() -> mvc.perform(post(path + "/jobs/" + job + "/check"))
                    .andExpect(jsonPath("$.status").value("DEGRADED")));
            try {
                assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
                mvc.perform(body(patch(path), Map.of("name", "CI", "expectedVersion", "0", "token", token(SECOND))))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.version").value("1"));
            } finally {
                release.countDown();
            }
            pending.get(5, TimeUnit.SECONDS);
        }
        assertThat(rows(id).get(0).path("job").path("diagnostics").path("status").isNull()).isTrue();
        mvc.perform(post(path + "/jobs/" + job + "/check")).andExpect(jsonPath("$.status").value("SUCCESS"));
        assertThat(keyCommands.run(List.of("verify"))).isZero();
        jdbc.update("UPDATE external_job_connection SET key_id = 'missing-test-key' WHERE id = ?", UUID.fromString(id));
        assertThat(keyCommands.run(List.of("verify"))).isEqualTo(1);
        mvc.perform(post(path + "/check")).andExpect(jsonPath("$.errorCode").value("CREDENTIALS_UNAVAILABLE"));
    }

    @Test
    void sharedCliRotatesArchivedJenkinsCredentialsWithoutChangingTheirConfiguration() throws Exception {
        String id = created("Team A/Deploy");
        String jobId = rows(id).get(0).path("job").path("id").asText();
        mvc.perform(body(delete(API + "/" + id), Map.of("expectedVersion", "0", "jobIds", List.of(jobId))))
                .andExpect(status().isNoContent());
        UUID recordId = UUID.fromString(id);
        var config = Files.createTempFile("jenkins-test-rotate-", ".yaml");
        try {
            byte[] newKey = new byte[32];
            new java.security.SecureRandom().nextBytes(newKey);
            Files.writeString(config, Files.readString(keys).replace("active-key-id: test", "active-key-id: rotated")
                    + "  rotated: " + Base64.getEncoder().encodeToString(newKey) + "\n");
            var rotatedEncryption = new EncryptionService(config.toString());
            var cli = new CredentialKeyCommands(source, jdbc, rotatedEncryption, transactions);
            assertThat(cli.run(List.of("rotate", "--dry-run"))).isZero();
            assertThat(jdbc.queryForObject("SELECT key_id FROM external_job_connection WHERE id = ?", String.class, recordId))
                    .isEqualTo("test");
            assertThat(cli.run(List.of("rotate"))).isZero();
            var encrypted = jdbc.queryForObject("SELECT key_id, nonce, ciphertext FROM external_job_connection WHERE id = ?",
                    (row, index) -> new EncryptionService.Payload(row.getString("key_id"), row.getBytes("nonce"), row.getBytes("ciphertext")),
                    recordId);
            assertThat(encrypted.keyId()).isEqualTo("rotated");
            assertThat(rotatedEncryption.decrypt(encrypted, ExternalJobConnection.credentialContext(recordId)))
                    .isEqualTo(("fixture-user:" + FIRST).getBytes(StandardCharsets.UTF_8));
            assertThat(cli.run(List.of("verify"))).isZero();
            mvc.perform(get(API + "/" + id)).andExpect(jsonPath("$.active").value(false)).andExpect(jsonPath("$.version").value("1"));
        } finally {
            Files.deleteIfExists(config);
        }
    }

    @Test
    void neverFollowsRedirectsAndRetriesOnlyTransientReadFailures() throws Exception {
        mvc.perform(body(post(API), Map.of("name", "CI", "url", "https://not-allowed.example", "token", token(FIRST),
                "jobPaths", List.of("Team A/Deploy")))).andExpect(status().isBadRequest());
        var tries = new java.util.concurrent.atomic.AtomicInteger();
        INTERCEPTION.set((request, authorization) -> {
            if (BASIC_FIRST.equals(authorization) && request.getRequestURI().getPath().endsWith("/job/Deploy/api/json")) {
                tries.incrementAndGet();
                request.getResponseHeaders().set("Location", url() + "/redirect-target");
                reply(request, 302, "");
                return true;
            }
            return false;
        });
        mvc.perform(create(FIRST, List.of("Team A/Deploy"))).andExpect(status().isUnprocessableEntity());
        assertThat(tries.get()).isEqualTo(1);
        assertThat(REQUESTS).noneMatch(path -> path.endsWith("/redirect-target"));
        tries.set(0);
        INTERCEPTION.set((request, authorization) -> {
            if (BASIC_FIRST.equals(authorization) && request.getRequestURI().getPath().endsWith("/job/Deploy/api/json")
                    && tries.incrementAndGet() == 1) {
                request.getResponseHeaders().set("Retry-After", "0");
                reply(request, 503, "");
                return true;
            }
            return false;
        });
        mvc.perform(create(FIRST, List.of("Team A/Deploy"))).andExpect(status().isCreated());
        assertThat(tries.get()).isEqualTo(2);
    }

    private static UUID jobForPath(JsonNode rows, String path) {
        for (JsonNode node : rows) {
            if (path.equals(node.path("job").path("externalId").asText())) {
                return jobId(node);
            }
        }
        throw new AssertionError("Fixture job was not present: " + path);
    }

    private static UUID jobId(JsonNode node) {
        return UUID.fromString(node.path("job").path("id").asText());
    }

    private String created(String... jobs) throws Exception {
        return node(mvc.perform(create(FIRST, List.of(jobs))).andExpect(status().isCreated())).path("id").asText();
    }

    private JsonNode rows(String id) throws Exception {
        return node(mvc.perform(get(API + "/" + id + "/jobs")).andExpect(status().isOk()));
    }

    private JsonNode node(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private MockHttpServletRequestBuilder create(String token, List<String> jobs) throws Exception {
        return body(post(API), Map.of("name", "CI", "url", url(), "token", token(token), "jobPaths", jobs));
    }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Object value) throws Exception {
        return request.contentType("application/json").content(json.writeValueAsBytes(value));
    }

    private static String basic(String token) {
        return "Basic " + Base64.getEncoder().encodeToString(("fixture-user:" + token).getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> token(String value) {
        return Map.of("username", "fixture-user", "apiToken", value);
    }

    private static String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/jenkins";
    }

    private static void respond(HttpExchange request) throws IOException {
        var path = request.getRequestURI().getPath();
        REQUESTS.add(request.getRequestURI().getRawPath());
        String auth = request.getRequestHeaders().getFirst("Authorization");
        if (!request.getRequestMethod().equals("GET")) {
            reply(request, 405, "");
            return;
        }
        var interceptor = INTERCEPTION.get();
        if (interceptor != null && interceptor.run(request, auth)) {
            return;
        }
        if (path.endsWith("/whoAmI/api/json") && (auth == null || !List.of(BASIC_FIRST, BASIC_SECOND).contains(auth))) {
            if (ANONYMOUS_AUTHENTICATED.get()) {
                reply(request, 200, "{\"authenticated\":true,\"anonymous\":false,\"name\":\"fixture-user\"}");
            } else {
                reply(request, 200, "{\"authenticated\":false,\"anonymous\":true,\"name\":\"anonymous\"}");
            }
            return;
        }
        if (auth == null || !List.of(BASIC_FIRST, BASIC_SECOND).contains(auth)) {
            reply(request, 403, "");
        } else if (path.endsWith("/whoAmI/api/json")) {
            reply(request, 200, "{\"authenticated\":true,\"anonymous\":false,\"name\":\"fixture-user\"}");
        } else if (path.equals("/jenkins/api/json")) {
            reply(request, 200, "{\"_class\":\"hudson.model.Hudson\"}");
        } else {
            String name = path.replaceFirst("^/jenkins/job/", "").replaceFirst("/api/json$", "").replace("/job/", "/");
            JobMetadata metadata = JOBS.get(name);
            if (metadata == null) {
                reply(request, 404, "");
                return;
            }
            String shortName = name.substring(name.lastIndexOf('/') + 1);
            reply(request, 200, "{\"_class\":\"" + metadata.type() + "\",\"fullName\":\"" + name + "\",\"name\":\"" + shortName
                    + "\"" + (metadata.properties() == null ? "" : ",\"property\":" + metadata.properties()) + "}");
        }
    }

    private static void reply(HttpExchange request, int status, String value) throws IOException {
        try (request) {
            byte[] data = value.getBytes(StandardCharsets.UTF_8);
            request.getResponseHeaders().set("Content-Type", "application/json");
            request.sendResponseHeaders(status, data.length == 0 ? -1 : data.length);
            if (data.length > 0) {
                request.getResponseBody().write(data);
            }
        }
    }

    private record JobMetadata(String type, String properties) {}

    @FunctionalInterface
    private interface Interception {
        boolean run(HttpExchange request, String auth) throws IOException;
    }
}
