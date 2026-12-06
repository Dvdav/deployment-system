package io.github.dvdav.deploymentsystem.environment;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import io.github.dvdav.deploymentsystem.environment.Environment.Group;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class EnvironmentService {
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{Nd} _-]{1,15}");
    private final EnvironmentRepository repository;

    EnvironmentService(EnvironmentRepository repository) {
        this.repository = repository;
    }

    public List<Environment> listEnvironments(boolean includeArchived) {
        return repository.listEnvironments(includeArchived);
    }

    public Environment getEnvironment(UUID id) {
        return repository.findEnvironment(id).orElseThrow(EnvironmentMissing::new);
    }

    @Transactional(timeoutString = "${deployment.environment.transaction-timeout-seconds}")
    public Environment create(String input) {
        String name = normalize(input);
        repository.configureTransaction();
        repository.lockGroup(Environment.Group.DEVELOPMENT);
        var conflicts = repository.lockIdsByName(name);
        if (!conflicts.isEmpty()) {
            var existing = repository.findEnvironment(conflicts.getFirst()).orElseThrow();
            if (existing.status() == Environment.Status.ARCHIVED) {
                throw new Conflict("ENVIRONMENT_ARCHIVED", "An archived environment has this name.", existing);
            }
            throw new Conflict("ENVIRONMENT_NAME_EXISTS", "Environment name already exists.", null);
        }
        UUID id = UUID.randomUUID();
        repository.insertEnvironment(id, name);
        return repository.findEnvironment(id).orElseThrow();
    }

    @Transactional(timeoutString = "${deployment.environment.transaction-timeout-seconds}")
    public Environment rename(UUID id, String input, Long expectedVersion) {
        String name = normalize(input);
        if (expectedVersion == null || expectedVersion < 0) {
            throw new InvalidInput("Expected a non-negative integer version.");
        }
        repository.configureTransaction();
        var existing = lockEnvironment(id, expectedVersion);
        if (existing.status() == Environment.Status.ARCHIVED) {
            throw new Conflict("ENVIRONMENT_ARCHIVED", "Archived environments are read-only.", null);
        }
        if (existing.name().equals(name)) {
            return existing;
        }
        repository.rename(id, name);
        return repository.findEnvironment(id).orElseThrow();
    }

    @Transactional(timeoutString = "${deployment.environment.transaction-timeout-seconds}")
    public Environment changeStatus(UUID id, String expectedVersion, Environment.Status target) {
        long version = parseVersion(expectedVersion);
        repository.configureTransaction();
        var group = getEnvironment(id)
                .environmentGroup();
        repository.lockGroup(group);
        var existing = lockEnvironment(id, version);
        if (existing.environmentGroup() != group) {
            throw new Conflict("VERSION_CONFLICT", "Environment group has changed.", null);
        }
        if (existing.status() == target) {
            throw new Conflict("ENVIRONMENT_ALREADY_" + target, "Environment is already " + target + ".", null);
        }
        int position = existing.sortOrder();
        if (target == Environment.Status.ARCHIVED) {
            repository.closePositionGap(group, position);
        } else {
            position = repository.countActive(group);
        }
        repository.updateStatus(id, target, position);
        return repository.findEnvironment(id).orElseThrow();
    }

    @Transactional(timeoutString = "${deployment.environment.transaction-timeout-seconds}")
    public List<Environment> reorder(OrderRequest request) {
        if (request.groups() == null || request.groups().isEmpty() || request.groups().size() > 2) {
            throw new InvalidInput("Specify one or two affected groups.");
        }
        var groups = new EnumMap<Group, List<OrderItem>>(Group.class);
        var desired = new HashMap<UUID, Position>();
        for (var orderRequest : request.groups()) {
            if (orderRequest == null || orderRequest.environmentGroup() == null || orderRequest.environments() == null
                    || groups.put(orderRequest.environmentGroup(), orderRequest.environments()) != null) {
                throw new InvalidInput("Each group must appear once with its complete environment list.");
            }
            int index = 0;
            for (var item : orderRequest.environments()) {
                if (item == null || item.id() == null) {
                    throw new InvalidInput("Environment ID is required.");
                }
                var position = new Position(orderRequest.environmentGroup(), index++, parseVersion(item.expectedVersion()));
                if (desired.put(item.id(), position) != null) {
                    throw new InvalidInput("Duplicate environment ID.");
                }
            }
        }
        repository.configureTransaction();
        groups.keySet().forEach(repository::lockGroup);
        var versions = repository.lockActiveVersions(groups.keySet());
        if (!versions.keySet().equals(desired.keySet())) {
            throw new Conflict("GROUP_MEMBERSHIP_CHANGED", "Group membership has changed.", null);
        }
        for (var entry : desired.entrySet()) {
            var position = entry.getValue();
            if (position.version() != versions.get(entry.getKey())) {
                throw new Conflict("VERSION_CONFLICT", "Environment has changed.", null);
            }
            repository.updatePosition(entry.getKey(), position.group(), position.index());
        }
        return repository.listEnvironments(false).stream()
                .filter(row -> groups.containsKey(row.environmentGroup())).toList();
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Hosts hosts(UUID id) {
        var environment = getEnvironment(id);
        return new Hosts(repository.listHosts(id), Long.toString(environment.version()));
    }

    private Environment lockHostMembership(UUID id, long expectedVersion) {
        repository.configureTransaction();
        var environment = lockEnvironment(id, expectedVersion);
        if (environment.status() == Environment.Status.ARCHIVED) {
            throw new Conflict("ENVIRONMENT_ARCHIVED", "Archived environments are read-only.", null);
        }
        return environment;
    }

    @Transactional(timeoutString = "${deployment.environment.transaction-timeout-seconds}")
    public HostChange addHost(UUID id, String input, Long expectedVersion) {
        String name = HostName.normalize(input);
        if (expectedVersion == null || expectedVersion < 0) {
            throw new InvalidInput("Expected a non-negative integer version.");
        }
        var environment = lockHostMembership(id, expectedVersion);
        UUID hostId = repository.findOrCreateHost(name);
        boolean added = repository.linkHost(id, hostId);
        long version = added ? repository.incrementVersion(id) : environment.version();
        return new HostChange(new Environment.Host(hostId, name), Long.toString(version), added);
    }

    @Transactional(timeoutString = "${deployment.environment.transaction-timeout-seconds}")
    public String unlink(UUID id, UUID hostId, String expectedVersion) {
        lockHostMembership(id, parseVersion(expectedVersion));
        if (!repository.unlinkHost(id, hostId)) {
            throw new MissingLink();
        }
        return Long.toString(repository.incrementVersion(id));
    }

    private Environment lockEnvironment(UUID id, long version) {
        var existing = repository.findForUpdate(id).orElseThrow(EnvironmentMissing::new);
        if (existing.version() != version) {
            throw new Conflict("VERSION_CONFLICT", "Environment has changed.", null);
        }
        return existing;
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

    record OrderItem(UUID id, String expectedVersion) {}

    record GroupOrder(Group environmentGroup, List<OrderItem> environments) {}

    record OrderRequest(List<GroupOrder> groups) {}

    private record Position(Group group, int index, long version) {}

    record Hosts(List<Environment.Host> hosts, String version) {}

    record HostChange(Environment.Host host, String version, boolean added) {}

    static class EnvironmentMissing extends RuntimeException {}

    static class MissingLink extends RuntimeException {}

    static class InvalidInput extends RuntimeException {
        InvalidInput(String message) { super(message); }
    }

    static class Conflict extends RuntimeException {
        final String code;
        final Environment archived;

        Conflict(String code, String message, Environment archived) {
            super(message);
            this.code = code;
            this.archived = archived;
        }
    }
}
