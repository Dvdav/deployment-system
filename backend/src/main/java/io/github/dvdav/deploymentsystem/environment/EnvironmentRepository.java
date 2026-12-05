package io.github.dvdav.deploymentsystem.environment;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class EnvironmentRepository {
    public enum Group { DEVELOPMENT, TESTING, PRODUCTION }
    public enum Status { ACTIVE, ARCHIVED }

    public record Environment(UUID id, String name, Group environmentGroup, Status status,
                              int sortOrder, long version) {}
    public record Host(UUID id, String name) {}

    private static final RowMapper<Environment> ENVIRONMENT_MAPPER = (row, index) -> new Environment(row.getObject("id", UUID.class), row.getString("name"),
                        Group.valueOf(row.getString("environment_group")), Status.valueOf(row.getString("status")),
                        row.getInt("sort_order"), row.getLong("version"));

    private final JdbcTemplate jdbc;

    public EnvironmentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Environment> listEnvironments(boolean includeArchived) {
        return jdbc.query("""
                SELECT id, name, environment_group, status, sort_order, version
                FROM environment
                WHERE status = 'ACTIVE' OR ?
                ORDER BY CASE environment_group WHEN 'DEVELOPMENT' THEN 1 WHEN 'TESTING' THEN 2 ELSE 3 END,
                         status, sort_order, id
                """, ENVIRONMENT_MAPPER, includeArchived);
    }

    public Optional<Environment> findEnvironment(UUID id) {
        return jdbc.query("""
                SELECT id, name, environment_group, status, sort_order, version
                FROM environment WHERE id = ?
                """, ENVIRONMENT_MAPPER, id).stream().findFirst();
    }

    public List<Host> listHosts(UUID environmentId) {
        return jdbc.query("""
                SELECT h.id, h.name FROM inventory_host h
                JOIN environment_inventory_host link ON link.inventory_host_id = h.id
                WHERE link.environment_id = ? ORDER BY h.name
                """, (row, index) -> new Host(row.getObject("id", UUID.class), row.getString("name")),
                environmentId);
    }
}
