package io.github.dvdav.deploymentsystem.environment;

import java.time.Duration;
import java.util.UUID;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import io.github.dvdav.deploymentsystem.environment.EnvironmentRepository.Group;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.annotation.Transactional;

@Service
class EnvironmentWrites {
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{Nd} _-]{1,15}");
    private final JdbcTemplate jdbc;
    private final EnvironmentRepository repository;
    private final Duration lockTimeout;

    EnvironmentWrites(JdbcTemplate jdbc, EnvironmentRepository repository,
                      @Value("${deployment.environment.lock-timeout}") Duration lockTimeout) {
        this.jdbc = jdbc;
        this.repository = repository;
        this.lockTimeout = lockTimeout;
    }

    @Transactional(timeoutString = "${deployment.environment.transaction-timeout-seconds}")
    public EnvironmentRepository.Environment create(String input) {
        String name = normalize(input);
        configureTransaction();
        lockGroup(EnvironmentRepository.Group.DEVELOPMENT);
        var conflicts = jdbc.queryForList("SELECT id FROM environment WHERE lower(name) = lower(?) FOR UPDATE",
                UUID.class, name);
        if (!conflicts.isEmpty()) {
            var existing = repository.findEnvironment(conflicts.getFirst()).orElseThrow();
            if (existing.status() == EnvironmentRepository.Status.ARCHIVED) {
                throw new Conflict("ENVIRONMENT_ARCHIVED", "An archived environment has this name.", existing);
            }
            throw new Conflict("ENVIRONMENT_NAME_EXISTS", "Environment name already exists.", null);
        }
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO environment (id, name, environment_group, status, sort_order)
                SELECT ?, ?, 'DEVELOPMENT', 'ACTIVE', count(*)
                FROM environment WHERE environment_group = 'DEVELOPMENT' AND status = 'ACTIVE'
                """, id, name);
        return repository.findEnvironment(id).orElseThrow();
    }

    @Transactional(timeoutString = "${deployment.environment.transaction-timeout-seconds}")
    public EnvironmentRepository.Environment rename(UUID id, String input, String expectedVersion) {
        String name = normalize(input);
        long version = parseVersion(expectedVersion);
        configureTransaction();
        var existing = lockEnvironment(id, version);
        if (existing.status() == EnvironmentRepository.Status.ARCHIVED) {
            throw new Conflict("ENVIRONMENT_ARCHIVED", "Archived environments are read-only.", null);
        }
        if (existing.name().equals(name)) {
            return existing;
        }
        jdbc.update("UPDATE environment SET name = ?, version = version + 1 WHERE id = ?", name, id);
        return repository.findEnvironment(id).orElseThrow();
    }

    @Transactional(timeoutString = "${deployment.environment.transaction-timeout-seconds}")
    public EnvironmentRepository.Environment changeStatus(UUID id, String expectedVersion,
                                                          EnvironmentRepository.Status target) {
        long version = parseVersion(expectedVersion);
        configureTransaction();
        var group = repository.findEnvironment(id).orElseThrow(EnvironmentController.EnvironmentMissing::new)
                .environmentGroup();
        lockGroup(group);
        var existing = lockEnvironment(id, version);
        if (existing.environmentGroup() != group) {
            throw new Conflict("VERSION_CONFLICT", "Environment group has changed.", null);
        }
        if (existing.status() == target) {
            throw new Conflict("ENVIRONMENT_ALREADY_" + target, "Environment is already " + target + ".", null);
        }
        int position = existing.sortOrder();
        if (target == EnvironmentRepository.Status.ARCHIVED) {
            jdbc.update("""
                    UPDATE environment SET sort_order = sort_order - 1, version = version + 1
                    WHERE environment_group = ? AND status = 'ACTIVE' AND sort_order > ?
                    """, group.name(), position);
        } else {
            position = jdbc.queryForObject("""
                    SELECT count(*) FROM environment WHERE environment_group = ? AND status = 'ACTIVE'
                    """, Integer.class, group.name());
        }
        jdbc.update("UPDATE environment SET status = ?, sort_order = ?, version = version + 1 WHERE id = ?",
                target.name(), position, id);
        return repository.findEnvironment(id).orElseThrow();
    }

    record OrderItem(UUID id, String expectedVersion) {}
    record GroupOrder(Group environmentGroup, List<OrderItem> environments) {}
    record OrderRequest(List<GroupOrder> groups) {}
    private record Position(Group group, int index, long version) {}

    @Transactional(timeoutString = "${deployment.environment.transaction-timeout-seconds}")
    public List<EnvironmentRepository.Environment> reorder(OrderRequest request) {
        if (request.groups() == null || request.groups().isEmpty() || request.groups().size() > 2) {
            throw new InvalidInput("Specify one or two affected groups.");
        }
        var groups = new EnumMap<Group, List<OrderItem>>(Group.class);
        var desired = new HashMap<UUID, Position>();
        for (var entry : request.groups()) {
            if (entry == null || entry.environmentGroup() == null || entry.environments() == null
                    || groups.put(entry.environmentGroup(), entry.environments()) != null) {
                throw new InvalidInput("Each group must appear once with its complete environment list.");
            }
            int index = 0;
            for (var item : entry.environments()) {
                if (item == null || item.id() == null) {
                    throw new InvalidInput("Environment ID is required.");
                }
                var position = new Position(entry.environmentGroup(), index++, parseVersion(item.expectedVersion()));
                if (desired.put(item.id(), position) != null) {
                    throw new InvalidInput("Duplicate environment ID.");
                }
            }
        }
        configureTransaction();
        groups.keySet().forEach(this::lockGroup);
        var versions = new HashMap<UUID, Long>();
        for (Group group : groups.keySet()) {
            jdbc.query("""
                    SELECT id, version FROM environment WHERE environment_group = ? AND status = 'ACTIVE'
                    ORDER BY id FOR UPDATE
                    """, row -> {
                        versions.put(row.getObject("id", UUID.class), row.getLong("version"));
                    }, group.name());
        }
        if (!versions.keySet().equals(desired.keySet())) {
            throw new Conflict("GROUP_MEMBERSHIP_CHANGED", "Group membership has changed.", null);
        }
        for (var entry : desired.entrySet()) {
            var position = entry.getValue();
            if (position.version() != versions.get(entry.getKey())) {
                throw new Conflict("VERSION_CONFLICT", "Environment has changed.", null);
            }
            jdbc.update("""
                    UPDATE environment SET environment_group = ?, sort_order = ?, version = version + 1
                    WHERE id = ? AND (environment_group <> ? OR sort_order <> ?)
                    """, position.group().name(), position.index(), entry.getKey(),
                    position.group().name(), position.index());
        }
        return repository.listEnvironments(false).stream()
                .filter(row -> groups.containsKey(row.environmentGroup())).toList();
    }

    record Hosts(List<EnvironmentRepository.Host> hosts, String version) {}
    record HostChange(EnvironmentRepository.Host host, String version, boolean added) {}

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Hosts hosts(UUID id) {
        var environment = repository.findEnvironment(id).orElseThrow(EnvironmentController.EnvironmentMissing::new);
        return new Hosts(repository.listHosts(id), Long.toString(environment.version()));
    }

    private EnvironmentRepository.Environment lockHostMembership(UUID id, String expectedVersion) {
        configureTransaction();
        var environment = lockEnvironment(id, parseVersion(expectedVersion));
        if (environment.status() == EnvironmentRepository.Status.ARCHIVED) {
            throw new Conflict("ENVIRONMENT_ARCHIVED", "Archived environments are read-only.", null);
        }
        return environment;
    }

    @Transactional(timeoutString = "${deployment.environment.transaction-timeout-seconds}")
    public HostChange addHost(UUID id, String input, String expectedVersion) {
        String name = HostName.normalize(input);
        var environment = lockHostMembership(id, expectedVersion);
        jdbc.update("INSERT INTO inventory_host VALUES (?, ?) ON CONFLICT (name) DO NOTHING", UUID.randomUUID(), name);
        var hostId = jdbc.queryForObject("SELECT id FROM inventory_host WHERE name = ?", UUID.class, name);
        boolean added = jdbc.update("INSERT INTO environment_inventory_host VALUES (?, ?) ON CONFLICT DO NOTHING",
                id, hostId) == 1;
        long version = added ? incrementVersion(id) : environment.version();
        return new HostChange(new EnvironmentRepository.Host(hostId, name), Long.toString(version), added);
    }

    @Transactional(timeoutString = "${deployment.environment.transaction-timeout-seconds}")
    public String unlink(UUID id, UUID hostId, String expectedVersion) {
        lockHostMembership(id, expectedVersion);
        if (jdbc.update("DELETE FROM environment_inventory_host WHERE environment_id = ? AND inventory_host_id = ?",
                id, hostId) == 0) {
            throw new MissingLink();
        }
        return Long.toString(incrementVersion(id));
    }

    static class MissingLink extends RuntimeException {}

    private long incrementVersion(UUID id) {
        return jdbc.queryForObject("UPDATE environment SET version = version + 1 WHERE id = ? RETURNING version",
                Long.class, id);
    }

    private void lockGroup(EnvironmentRepository.Group group) {
        limitLockWait((ConnectionHolder) TransactionSynchronizationManager.getResource(jdbc.getDataSource()));
        int key = switch (group) {
            case DEVELOPMENT -> 1;
            case TESTING -> 2;
            case PRODUCTION -> 3;
        };
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(17491, ?)", Object.class, key);
    }

    private EnvironmentRepository.Environment lockEnvironment(UUID id, long version) {
        if (jdbc.queryForList("SELECT id FROM environment WHERE id = ? FOR UPDATE", UUID.class, id).isEmpty()) {
            throw new EnvironmentController.EnvironmentMissing();
        }
        var existing = repository.findEnvironment(id).orElseThrow();
        if (existing.version() != version) {
            throw new Conflict("VERSION_CONFLICT", "Environment has changed.", null);
        }
        return existing;
    }

    private void configureTransaction() {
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

    private static long parseVersion(String value) {
        try {
            long version = Long.parseLong(value);
            if (version >= 0) {
                return version;
            }
        } catch (NumberFormatException ignored) {
            // Report the same validation error for missing and out-of-range versions.
        }
        throw new InvalidInput("Expected a non-negative integer version.");
    }

    private static String normalize(String value) {
        String name = value == null ? "" : value.strip();
        if (!NAME.matcher(name).matches()) {
            throw new InvalidInput("Use 1 to 15 letters, digits, spaces, hyphens or underscores.");
        }
        return name;
    }

    static class InvalidInput extends RuntimeException {
        InvalidInput(String message) { super(message); }
    }

    static class Conflict extends RuntimeException {
        final String code;
        final EnvironmentRepository.Environment archived;

        Conflict(String code, String message, EnvironmentRepository.Environment archived) {
            super(message);
            this.code = code;
            this.archived = archived;
        }
    }
}
