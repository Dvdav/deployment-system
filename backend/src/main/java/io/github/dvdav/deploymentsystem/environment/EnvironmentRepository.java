package io.github.dvdav.deploymentsystem.environment;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class EnvironmentRepository {

    private static final RowMapper<Environment> ENVIRONMENT_MAPPER = (row, index) -> new Environment(row.getObject("id", UUID.class), row.getString("name"),
                        Environment.Group.valueOf(row.getString("environment_group")), Environment.Status.valueOf(row.getString("status")),
                        row.getInt("sort_order"), row.getLong("version"));

    private final JdbcTemplate jdbc;
    private final Duration lockTimeout;

    public EnvironmentRepository(JdbcTemplate jdbc,
                                 @Value("${deployment.environment.lock-timeout}") Duration lockTimeout) {
        this.jdbc = jdbc;
        this.lockTimeout = lockTimeout;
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

    public List<Environment.Host> listHosts(UUID environmentId) {
        return jdbc.query("""
                SELECT h.id, h.name FROM inventory_host h
                JOIN environment_inventory_host link ON link.inventory_host_id = h.id
                WHERE link.environment_id = ? ORDER BY h.name
                """, (row, index) -> new Environment.Host(row.getObject("id", UUID.class), row.getString("name")),
                environmentId);
    }

    List<UUID> lockIdsByName(String name) {
        return jdbc.queryForList("SELECT id FROM environment WHERE lower(name) = lower(?) FOR UPDATE",
                UUID.class, name);
    }

    void insertEnvironment(UUID id, String name) {
        jdbc.update("""
                INSERT INTO environment (id, name, environment_group, status, sort_order)
                SELECT ?, ?, 'DEVELOPMENT', 'ACTIVE', count(*)
                FROM environment WHERE environment_group = 'DEVELOPMENT' AND status = 'ACTIVE'
                """, id, name);
    }

    void rename(UUID id, String name) {
        jdbc.update("UPDATE environment SET name = ?, version = version + 1 WHERE id = ?", name, id);
    }

    void closePositionGap(Environment.Group group, int position) {
        jdbc.update("""
                UPDATE environment SET sort_order = sort_order - 1, version = version + 1
                WHERE environment_group = ? AND status = 'ACTIVE' AND sort_order > ?
                """, group.name(), position);
    }

    int countActive(Environment.Group group) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM environment WHERE environment_group = ? AND status = 'ACTIVE'
                """, Integer.class, group.name());
    }

    void updateStatus(UUID id, Environment.Status target, int position) {
        jdbc.update("UPDATE environment SET status = ?, sort_order = ?, version = version + 1 WHERE id = ?",
                target.name(), position, id);
    }

    Map<UUID, Long> lockActiveVersions(Iterable<Environment.Group> groups) {
        var versions = new HashMap<UUID, Long>();
        for (Environment.Group group : groups) {
            jdbc.query("""
                    SELECT id, version FROM environment WHERE environment_group = ? AND status = 'ACTIVE'
                    ORDER BY id FOR UPDATE
                    """, row -> {
                        versions.put(row.getObject("id", UUID.class), row.getLong("version"));
                    }, group.name());
        }
        return versions;
    }

    void updatePosition(UUID id, Environment.Group group, int index) {
        jdbc.update("""
                UPDATE environment SET environment_group = ?, sort_order = ?, version = version + 1
                WHERE id = ? AND (environment_group <> ? OR sort_order <> ?)
                """, group.name(), index, id,
                group.name(), index);
    }

    UUID findOrCreateHost(String name) {
        jdbc.update("INSERT INTO inventory_host VALUES (?, ?) ON CONFLICT (name) DO NOTHING", UUID.randomUUID(), name);
        return jdbc.queryForObject("SELECT id FROM inventory_host WHERE name = ?", UUID.class, name);
    }

    boolean linkHost(UUID id, UUID hostId) {
        return jdbc.update("INSERT INTO environment_inventory_host VALUES (?, ?) ON CONFLICT DO NOTHING",
                id, hostId) == 1;
    }

    boolean unlinkHost(UUID id, UUID hostId) {
        return jdbc.update("DELETE FROM environment_inventory_host WHERE environment_id = ? AND inventory_host_id = ?",
                id, hostId) != 0;
    }

    long incrementVersion(UUID id) {
        return jdbc.queryForObject("UPDATE environment SET version = version + 1 WHERE id = ? RETURNING version",
                Long.class, id);
    }

    void lockGroup(Environment.Group group) {
        limitLockWait((ConnectionHolder) TransactionSynchronizationManager.getResource(jdbc.getDataSource()));
        int key = switch (group) {
            case DEVELOPMENT -> 1;
            case TESTING -> 2;
            case PRODUCTION -> 3;
        };
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(17491, ?)", Object.class, key);
    }

    void configureTransaction() {
        var holder = (ConnectionHolder) TransactionSynchronizationManager.getResource(jdbc.getDataSource());
        // Spring applies the remaining deadline to JDBC statements. Check it again before commit,
        // including time spent mapping results after the last statement.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void beforeCommit(boolean readOnly) {
                holder.getTimeToLiveInMillis();
            }
        });
        limitLockWait(holder);
    }

    private void limitLockWait(ConnectionHolder holder) {
        jdbc.queryForObject("SELECT set_config('lock_timeout', ?, true)", String.class,
                Math.max(1, Math.min(lockTimeout.toMillis(), holder.getTimeToLiveInMillis())) + "ms");
    }

    Optional<Environment> findForUpdate(UUID id) {
        return jdbc.query("""
                SELECT id, name, environment_group, status, sort_order, version
                FROM environment WHERE id = ? FOR UPDATE
                """, ENVIRONMENT_MAPPER, id).stream().findFirst();
    }

    boolean reserveOperation(UUID id) {
        return jdbc.update("INSERT INTO environment_operation VALUES (?, 0, '') ON CONFLICT DO NOTHING", id) == 1;
    }

    void saveOperationResult(UUID id, int status, String response) {
        jdbc.update("UPDATE environment_operation SET status = ?, response = ? WHERE id = ?",
                status, response, id);
    }

    OperationReceipt findOperationResult(UUID id) {
        return jdbc.queryForObject("SELECT status, response FROM environment_operation WHERE id = ?",
                (row, index) -> new OperationReceipt(row.getInt(1), row.getString(2)), id);
    }
}
