package io.github.dvdav.deploymentsystem.environment;

import java.util.UUID;
import java.util.Map;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.BeforeEach;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

@Testcontainers
@SpringBootTest(webEnvironment = RANDOM_PORT, properties = {
        "deployment.environment.transaction-timeout-seconds=3",
        "deployment.environment.lock-timeout=2500ms"
})
class EnvironmentApiTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.12");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void resetFixtures() {
        jdbc.update("DELETE FROM environment_inventory_host");
        jdbc.update("DELETE FROM inventory_host");
        jdbc.update("DELETE FROM environment");
    }

    @Test
    void checksCommittedAndDelayedOperationsWithoutReplayingWrites() {
        var headers = new org.springframework.http.HttpHeaders();
        UUID key = UUID.randomUUID();
        headers.set("X-Operation-Id", key.toString());
        var request = new org.springframework.http.HttpEntity<>(Map.of("name", "receipt"), headers);
        var created = http.postForEntity("/api/environments", request, JsonNode.class);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        var receipt = http.postForObject("/api/environments/operations/" + key + "/resolve", null, JsonNode.class);
        assertThat(receipt.get("response").asText()).contains(created.getBody().get("id").asText());
        var late = UUID.randomUUID();
        var absent = http.postForObject("/api/environments/operations/" + late + "/resolve", null, JsonNode.class);
        assertThat(absent.get("status").asInt()).isZero();
        headers.set("X-Operation-Id", late.toString());
        var delayed = http.postForEntity("/api/environments",
                new org.springframework.http.HttpEntity<>(Map.of("name", "late"), headers), JsonNode.class);
        assertThat(delayed.getBody().get("code").asText()).isEqualTo("OPERATION_USED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM environment", Integer.class)).isOne();
    }

    @Test
    void sharesCanonicalHostsAndChecksVersionBeforeDuplicateLink() throws Exception {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        jdbc.update("INSERT INTO environment VALUES (?, 'a', 'TESTING','ACTIVE',0,0),(?, 'b','TESTING','ACTIVE',1,0)", a,b);
        String url = "/api/environments/" + a + "/hosts";
        String other = "/api/environments/" + b + "/hosts";
        var body = Map.of("name", " HOST.example. ", "expectedVersion", 0);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> http.postForEntity(url, body, JsonNode.class));
            var second = pool.submit(() -> http.postForEntity(other, body, JsonNode.class));
            assertThat(first.get().getStatusCode().value()).isEqualTo(201);
            assertThat(second.get().getStatusCode().value()).isEqualTo(201);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_host", Integer.class)).isOne();
        assertThat(http.postForObject(url, body, JsonNode.class).get("code").asText()).isEqualTo("VERSION_CONFLICT");
        assertThat(http.postForObject(url, Map.of("name","new","expectedVersion",0), JsonNode.class)
                .get("code").asText()).isEqualTo("VERSION_CONFLICT");
        var repeated = http.postForEntity(url, Map.of("name", "host.example", "expectedVersion", 1), JsonNode.class);
        assertThat(repeated.getStatusCode().value()).isEqualTo(200);
        assertThat(repeated.getBody().get("version").asText()).isEqualTo("1");
        var hosts = http.getForObject(url, JsonNode.class);
        assertThat(hosts.at("/hosts/0/name").asText()).isEqualTo("host.example");
        String unlink = url + "/" + hosts.at("/hosts/0/id").asText();
        http.delete(unlink + "?expectedVersion=1");
        var missing = http.exchange(unlink + "?expectedVersion=2", org.springframework.http.HttpMethod.DELETE,null,JsonNode.class);
        assertThat(missing.getBody().get("code").asText()).isEqualTo("HOST_LINK_NOT_FOUND");
        assertThat(http.getForObject(other, JsonNode.class).at("/hosts/0/name").asText()).isEqualTo("host.example");
        jdbc.update("UPDATE environment SET status='ARCHIVED' WHERE id=?", a);
        assertThat(http.postForObject(url,Map.of("name","new","expectedVersion",2),JsonNode.class)
                .get("code").asText()).isEqualTo("ENVIRONMENT_ARCHIVED");
    }

    @Test
    void concurrentAddsToOneEnvironmentCommitOnceAndSnapshotsMatchVersions() throws Exception {
        var id = UUID.randomUUID();
        jdbc.update("INSERT INTO environment VALUES (?, 'shared', 'TESTING','ACTIVE',0,0)", id);
        String url = "/api/environments/" + id + "/hosts";
        var body = Map.of("name", "one", "expectedVersion", 0);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> http.postForEntity(url, body, JsonNode.class));
            var b = pool.submit(() -> http.postForEntity(url, body, JsonNode.class));
            assertThat(java.util.List.of(a.get().getStatusCode().value(), b.get().getStatusCode().value()))
                    .containsExactlyInAnyOrder(201, 409);
            var adding = pool.submit(() -> {
                for (int version = 1; version <= 8; version++) {
                    var add = http.postForEntity(url, Map.of("name", "host-" + version,
                            "expectedVersion", version), JsonNode.class);
                    assertThat(add.getStatusCode().value()).isEqualTo(201);
                }
            });
            do {
                var snapshot = http.getForObject(url, JsonNode.class);
                assertThat(snapshot.get("hosts").size()).isEqualTo(snapshot.get("version").asInt());
            } while (!adding.isDone());
            adding.get();
        }
    }

    @Test
    void normalizesLiteralAddressesAndRejectsConnectionParameters() {
        assertThat(HostName.normalize("2001:0DB8:0:0:0:0:0:1")).isEqualTo("2001:db8::1");
        assertThat(HostName.normalize("127.0.0.1")).isEqualTo("127.0.0.1");
        assertThat(HostName.normalize("LOCAL")).isEqualTo("local");
        for (String invalid : java.util.List.of("127.01.0.1", "256.0.0.1", "host:22", "https://example.com",
                "user@host", "10.1.1.1/24", "fe80::1%eth0", "a".repeat(64), "a..b", "[::1]")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> HostName.normalize(invalid))
                    .isInstanceOf(EnvironmentService.InvalidInput.class);
        }
    }

    @Test
    void reordersAtomicallyAcrossGroups() {
        var first = UUID.randomUUID();
        var last = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO environment VALUES (?, 'alpha', 'DEVELOPMENT', 'ACTIVE', 0, 0),
                (?, 'beta', 'DEVELOPMENT', 'ACTIVE', 1, 0),
                (gen_random_uuid(), 'prod', 'PRODUCTION', 'ACTIVE', 0, 5)
                """, first, last);
        var beta = new EnvironmentService.OrderItem(last, "0");
        var alpha = new EnvironmentService.OrderItem(first, "0");
        var dev = new EnvironmentService.GroupOrder(Environment.Group.DEVELOPMENT, java.util.List.of(beta));
        var test = new EnvironmentService.GroupOrder(Environment.Group.TESTING, java.util.List.of(alpha));
        var stale = new EnvironmentService.GroupOrder(test.environmentGroup(),
                java.util.List.of(new EnvironmentService.OrderItem(first, "2")));
        assertThat(order(dev, stale).get("code").asText()).isEqualTo("VERSION_CONFLICT");
        assertThat(order(dev).get("code").asText()).isEqualTo("GROUP_MEMBERSHIP_CHANGED");
        assertThat(order(dev, dev).get("code").asText()).isEqualTo("VALIDATION_ERROR");
        assertThat(jdbc.queryForList("SELECT version FROM environment WHERE environment_group = 'DEVELOPMENT'",
                Long.class)).containsExactly(0L, 0L);
        var result = order(test, dev);
        assertThat(result.size()).isEqualTo(2);
        assertThat(result.get(0).get("id").asText()).isEqualTo(last.toString());
        assertThat(result.get(1).get("environmentGroup").asText()).isEqualTo("TESTING");
        for (var row : result) {
            assertThat(row.get("sortOrder").asInt()).isZero();
            assertThat(row.get("version").asText()).isEqualTo("1");
        }
        var unchanged = order(new EnvironmentService.GroupOrder(test.environmentGroup(),
                java.util.List.of(new EnvironmentService.OrderItem(first, "1"))));
        assertThat(unchanged.get(0).get("version").asText()).isEqualTo("1");
    }

    private JsonNode order(EnvironmentService.GroupOrder... groups) {
        return http.exchange("/api/environments/order", org.springframework.http.HttpMethod.PUT,
                new org.springframework.http.HttpEntity<>(new EnvironmentService.OrderRequest(java.util.List.of(groups))),
                JsonNode.class).getBody();
    }

    @Test
    void archivesAndRestoresWithinOriginalGroupPreservingLinks() {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO environment VALUES
                (gen_random_uuid(), 'first', 'TESTING', 'ACTIVE', 0, 3),
                (?, 'middle', 'TESTING', 'ACTIVE', 1, 7),
                (gen_random_uuid(), 'last', 'TESTING', 'ACTIVE', 2, 4)
                """, id);
        jdbc.update("INSERT INTO inventory_host VALUES (gen_random_uuid(), 'test-host')");
        jdbc.update("INSERT INTO environment_inventory_host SELECT ?, id FROM inventory_host", id);
        String url = "/api/environments/" + id;
        var archive = http.exchange(url + "?expectedVersion=7", org.springframework.http.HttpMethod.DELETE,
                null, JsonNode.class);
        assertThat(archive.getStatusCode().value()).isEqualTo(200);
        assertThat(archive.getBody().get("status").asText()).isEqualTo("ARCHIVED");
        assertThat(archive.getBody().get("version").asText()).isEqualTo("8");
        var repeated = http.exchange(url + "?expectedVersion=8", org.springframework.http.HttpMethod.DELETE,
                null, JsonNode.class);
        assertThat(repeated.getBody().get("code").asText()).isEqualTo("ENVIRONMENT_ALREADY_ARCHIVED");
        var stale = http.postForEntity(url + "/restore", Map.of("expectedVersion", "7"), JsonNode.class);
        assertThat(stale.getBody().get("code").asText()).isEqualTo("VERSION_CONFLICT");
        var restored = http.postForObject(url + "/restore", Map.of("expectedVersion", "8"), JsonNode.class);
        assertThat(restored.get("id").asText()).isEqualTo(id.toString());
        assertThat(restored.get("environmentGroup").asText()).isEqualTo("TESTING");
        assertThat(restored.get("sortOrder").intValue()).isEqualTo(2);
        assertThat(restored.get("version").asText()).isEqualTo("9");
        assertThat(jdbc.queryForList("SELECT version FROM environment ORDER BY sort_order", Long.class))
                .containsExactly(3L, 5L, 9L);
        assertThat(jdbc.queryForObject("SELECT environment_id FROM environment_inventory_host", UUID.class))
                .isEqualTo(id);
    }

    @Test
    void createsAndRenamesWithVersionCheck() throws Exception {
        var created = http.postForEntity("/api/environments", Map.of("name", " QA "), JsonNode.class);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        var row = created.getBody();
        assertThat(row.get("name").textValue()).isEqualTo("QA");
        assertThat(row.get("sortOrder").intValue()).isZero();
        var duplicate = http.postForEntity("/api/environments", Map.of("name", "qa"), JsonNode.class);
        assertThat(duplicate.getBody().get("code").textValue()).isEqualTo("ENVIRONMENT_NAME_EXISTS");

        var patch = HttpRequest.newBuilder(URI.create(http.getRootUri() + "/api/environments/" + row.get("id").asText()))
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString("""
                        {"name":"Release QA","expectedVersion":0}""")).build();
        var client = HttpClient.newHttpClient();
        for (String invalid : java.util.List.of("null", "-1", "0.5", "9223372036854775808")) {
            var invalidPatch = HttpRequest.newBuilder(patch.uri()).header("Content-Type", "application/json")
                    .method("PATCH", HttpRequest.BodyPublishers.ofString(
                            "{\"name\":\"Release QA\",\"expectedVersion\":" + invalid + "}")).build();
            assertThat(client.send(invalidPatch, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
        }
        var renamed = client.send(patch, HttpResponse.BodyHandlers.ofString());
        assertThat(renamed.statusCode()).isEqualTo(200);
        var stale = client.send(patch, HttpResponse.BodyHandlers.ofString());
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(stale.body()).contains("VERSION_CONFLICT");
        assertThat(jdbc.queryForObject("SELECT version FROM environment WHERE name = 'Release QA'", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void sharesTransactionDeadlineAcrossTwoGroupLocks() throws Exception {
        var id = UUID.randomUUID();
        jdbc.update("INSERT INTO environment VALUES (?, 'alpha', 'DEVELOPMENT', 'ACTIVE', 0, 0)", id);
        var source = new EnvironmentService.GroupOrder(Environment.Group.DEVELOPMENT, java.util.List.of());
        var target = new EnvironmentService.GroupOrder(Environment.Group.TESTING,
                java.util.List.of(new EnvironmentService.OrderItem(id, "0")));
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             var first = jdbc.getDataSource().getConnection();
             var second = jdbc.getDataSource().getConnection();
             var firstLock = first.createStatement();
             var secondLock = second.createStatement()) {
            first.setAutoCommit(false);
            second.setAutoCommit(false);
            firstLock.execute("SELECT pg_advisory_xact_lock(17491, 1)");
            secondLock.execute("SELECT pg_advisory_xact_lock(17491, 2)");
            try {
                var response = executor.submit(() -> order(source, target));
                org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(2)).until(() ->
                        jdbc.queryForObject("""
                                SELECT EXISTS (SELECT FROM pg_locks WHERE locktype = 'advisory'
                                AND classid = 17491 AND objid = 1 AND NOT granted)
                                """, Boolean.class));
                Thread.sleep(1500);
                first.rollback();
                // A fresh 2.5s lock timeout here would miss this deadline.
                var problem = response.get(2, java.util.concurrent.TimeUnit.SECONDS);
                assertThat(problem.get("status").asInt()).isEqualTo(409);
                assertThat(problem.get("code").asText()).isEqualTo("RESOURCE_BUSY");
            } finally {
                first.rollback();
                second.rollback();
            }
        }
        assertThat(jdbc.queryForObject("SELECT version FROM environment WHERE id = ?", Long.class, id)).isZero();
        assertThat(order(source, target).get(0).get("environmentGroup").asText()).isEqualTo("TESTING");
    }

    @Test
    void returnsResourceBusyWhenAnotherTransactionLocksDevelopment() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute("SELECT pg_advisory_xact_lock(17491, 1)");
                var response = http.postForEntity("/api/environments", Map.of("name", "busy"), JsonNode.class);
                assertThat(response.getStatusCode().value()).isEqualTo(409);
                assertThat(response.getBody().get("code").textValue()).isEqualTo("RESOURCE_BUSY");
            } finally {
                connection.rollback();
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM environment", Integer.class)).isZero();
        var retry = http.postForEntity("/api/environments", Map.of("name", "busy"), JsonNode.class);
        assertThat(retry.getStatusCode().value()).isEqualTo(201);
    }

    @Test
    void rejectsArchivedNameWithRestoreDetailsAndValidatesInput() {
        var id = UUID.randomUUID();
        jdbc.update("INSERT INTO environment VALUES (?, 'Old', 'TESTING', 'ARCHIVED', 0, 3)", id);
        var archived = http.postForEntity("/api/environments", Map.of("name", "old"), JsonNode.class);
        assertThat(archived.getStatusCode().value()).isEqualTo(409);
        assertThat(archived.getBody().get("code").textValue()).isEqualTo("ENVIRONMENT_ARCHIVED");
        assertThat(archived.getBody().at("/archivedEnvironment/id").textValue()).isEqualTo(id.toString());
        for (String invalid : java.util.List.of(" ", "1234567890123456", "qa/prod")) {
            var response = http.postForEntity("/api/environments", Map.of("name", invalid), JsonNode.class);
            assertThat(response.getStatusCode().value()).isEqualTo(400);
            assertThat(response.getBody().get("code").textValue()).isEqualTo("VALIDATION_ERROR");
        }
    }

    @Test
    void listsActiveAndOptionallyArchivedAndReadsArchivedById() {
        var archivedId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO environment VALUES
                (?, 'uat', 'TESTING', 'ARCHIVED', 0, 9007199254740993),
                (gen_random_uuid(), 'dev', 'DEVELOPMENT', 'ACTIVE', 0, 0)
                """, archivedId);
        var active = http.getForObject("/api/environments", JsonNode.class);
        assertThat(active.size()).isOne();
        assertThat(active.get(0).get("name").asText()).isEqualTo("dev");
        var all = http.getForObject("/api/environments?includeArchived=true", JsonNode.class);
        var archived = http.getForObject("/api/environments/" + archivedId, JsonNode.class);
        assertThat(all.size()).isEqualTo(2);
        assertThat(all.get(1)).isEqualTo(archived);
        assertThat(archived.get("version").textValue()).isEqualTo("9007199254740993");
    }

    @Test
    void reportsMissingAndInvalidIdsAsProblems() {
        var missing = http.getForEntity("/api/environments/" + UUID.randomUUID(), JsonNode.class);
        assertThat(missing.getStatusCode().value()).isEqualTo(404);
        assertThat(missing.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(missing.getBody().get("code").asText()).isEqualTo("ENVIRONMENT_NOT_FOUND");
        var invalid = http.getForEntity("/api/environments/invalid", JsonNode.class);
        assertThat(invalid.getStatusCode().value()).isEqualTo(400);
        assertThat(invalid.getBody().get("code").asText()).isEqualTo("VALIDATION_ERROR");
    }
}
