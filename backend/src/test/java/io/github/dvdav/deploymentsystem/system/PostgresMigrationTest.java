package io.github.dvdav.deploymentsystem.system;

import io.github.dvdav.deploymentsystem.DeploymentSystemApplication;
import io.github.dvdav.deploymentsystem.environment.Environment;
import io.github.dvdav.deploymentsystem.environment.EnvironmentRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.flywaydb.core.internal.exception.FlywayMigrateException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class PostgresMigrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17.12");

    @Test
    void appliesBootstrapOnceAndReadsTechnicalDataThroughJdbc() {
        try (var application = start()) {
            var jdbc = application.getBean(JdbcTemplate.class);
            assertMigrationsAppliedOnce(jdbc);
            assertThat(jdbc.update("INSERT INTO system_info (id, value) VALUES (?, ?)", 1, "bootstrap"))
                    .isEqualTo(1);
        }

        try (var application = start()) {
            var jdbc = application.getBean(JdbcTemplate.class);
            assertMigrationsAppliedOnce(jdbc);
            assertThat(jdbc.queryForObject("SELECT value FROM system_info WHERE id = ?", String.class, 1))
                    .isEqualTo("bootstrap");
        }
    }

    @Test
    void persistsSharedHostAndRestrictsDeletionWhileLinked() {
        try (var application = start()) {
            var jdbc = application.getBean(JdbcTemplate.class);
            jdbc.update("""
                    INSERT INTO environment (id, name, environment_group, status, sort_order)
                    VALUES (gen_random_uuid(), 'dev', 'DEVELOPMENT', 'ACTIVE', 0),
                           (gen_random_uuid(), 'uat', 'TESTING', 'ARCHIVED', 0)
                    """);
            jdbc.update("INSERT INTO inventory_host VALUES (gen_random_uuid(), 'shared.example')");
            assertThat(jdbc.update("""
                    INSERT INTO environment_inventory_host
                    SELECT e.id, h.id FROM environment e CROSS JOIN inventory_host h
                    WHERE e.name IN ('dev', 'uat') AND h.name = 'shared.example'
                    """)).isEqualTo(2);
            var repository = application.getBean(EnvironmentRepository.class);
            var active = repository.listEnvironments(false);
            assertThat(active).extracting(Environment::name).containsExactly("dev");
            var all = repository.listEnvironments(true);
            assertThat(all).extracting(Environment::name).containsExactly("dev", "uat");
            var hosts = repository.listHosts(active.getFirst().id());
            assertThat(hosts).extracting(Environment.Host::name).containsExactly("shared.example");
            assertThat(repository.listHosts(all.getLast().id())).isEqualTo(hosts);

            for (String invalid : java.util.List.of(
                    "UPDATE environment SET environment_group = 'OTHER'",
                    "UPDATE environment SET status = 'OTHER'",
                    "UPDATE environment SET sort_order = -1",
                    "UPDATE environment SET version = -1",
                    "DELETE FROM environment WHERE name = 'dev'",
                    "INSERT INTO inventory_host VALUES (gen_random_uuid(), 'shared.example')",
                    "INSERT INTO environment_inventory_host SELECT * FROM environment_inventory_host")) {
                assertThatThrownBy(() -> jdbc.update(invalid)).as(invalid)
                        .isInstanceOf(DataIntegrityViolationException.class);
            }
            assertThatThrownBy(() -> jdbc.update("DELETE FROM inventory_host WHERE name = 'shared.example'"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("UPDATE environment SET name = 'UAT' WHERE name = 'dev'"))
                    .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
            assertThat(jdbc.queryForObject("SELECT version FROM environment WHERE name = 'dev'", Long.class))
                    .isZero();
        }
    }

    @Test
    void enforcesInventoryColumnConstraintsAndUsesOnlyThePlannedIndexes() {
        try (var application = start()) {
            var jdbc = application.getBean(JdbcTemplate.class);
            assertThat(jdbc.queryForList("""
                    SELECT table_name || '.' || column_name
                    FROM information_schema.columns
                    WHERE table_schema = current_schema()
                      AND table_name IN ('environment', 'inventory_host', 'environment_inventory_host')
                      AND is_nullable = 'NO'
                    """, String.class)).containsExactlyInAnyOrder(
                    "environment.id", "environment.name", "environment.environment_group", "environment.status",
                    "environment.sort_order", "environment.version", "inventory_host.id", "inventory_host.name",
                    "environment_inventory_host.environment_id", "environment_inventory_host.inventory_host_id");

            assertThat(jdbc.queryForList("""
                    SELECT table_name || '.' || column_name || '=' || character_maximum_length
                    FROM information_schema.columns
                    WHERE table_schema = current_schema()
                      AND table_name IN ('environment', 'inventory_host')
                      AND character_maximum_length IS NOT NULL
                    """, String.class)).containsExactlyInAnyOrder("environment.name=15",
                    "environment.environment_group=20", "environment.status=10", "inventory_host.name=253");

            var indexes = jdbc.query("""
                    SELECT indexname, indexdef FROM pg_indexes
                    WHERE schemaname = current_schema()
                      AND tablename IN ('environment', 'inventory_host', 'environment_inventory_host')
                    """, rows -> {
                var definitions = new java.util.HashMap<String, String>();
                while (rows.next()) {
                    definitions.put(rows.getString("indexname"), rows.getString("indexdef"));
                }
                return definitions;
            });
            assertThat(indexes).containsOnlyKeys("environment_pkey", "environment_name_uq",
                    "environment_group_status_order_idx", "inventory_host_pkey", "inventory_host_name_key",
                    "environment_inventory_host_pkey", "environment_inventory_host_host_idx");
            assertThat(indexes.get("environment_name_uq")).startsWith("CREATE UNIQUE INDEX ")
                    .contains("USING btree (lower(").doesNotContain(" WHERE ");
            assertThat(indexes.get("environment_group_status_order_idx"))
                    .endsWith("(environment_group, status, sort_order)");
            assertThat(indexes.get("inventory_host_name_key")).startsWith("CREATE UNIQUE INDEX ").endsWith("(name)");
            assertThat(indexes.get("environment_inventory_host_host_idx")).endsWith("(inventory_host_id)");
        }
    }

    @Test
    void preventsStartupWhenMigrationFails() {
        assertThatThrownBy(() -> {
            try (var application = start(
                    "--spring.flyway.default-schema=invalid_migration_test",
                    "--spring.flyway.locations=classpath:db/invalid-migration")) {
                assertThat(application.isActive()).isFalse();
            }
        }).hasStackTraceContaining(FlywayMigrateException.class.getName())
                .hasStackTraceContaining("V1__invalid.sql");
    }

    private ConfigurableApplicationContext start(String... arguments) {
        return new SpringApplicationBuilder(DeploymentSystemApplication.class)
                .initializers(context -> TestPropertyValues.of(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword()).applyTo(context))
                .web(WebApplicationType.NONE)
                .run(arguments);
    }

    private void assertMigrationsAppliedOnce(JdbcTemplate jdbc) {
        assertThat(jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank",
                String.class)).containsExactly("1", "2", "3", "4", "5", "6");
    }
}
