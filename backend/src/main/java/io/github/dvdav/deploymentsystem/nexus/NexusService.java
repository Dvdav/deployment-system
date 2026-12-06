package io.github.dvdav.deploymentsystem.nexus;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import io.github.dvdav.deploymentsystem.integration.CheckResult;
import io.github.dvdav.deploymentsystem.integration.DependencyGuard;
import io.github.dvdav.deploymentsystem.integration.DependencyGuard.Kind;
import io.github.dvdav.deploymentsystem.integration.DependencyGuard.Target;
import io.github.dvdav.deploymentsystem.security.EncryptionService;
import io.github.dvdav.deploymentsystem.security.EncryptionService.Payload;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static io.github.dvdav.deploymentsystem.nexus.NexusModels.*;

@Service
public class NexusService {
    private final NexusStore store;
    private final EncryptionService encryption;
    private final NexusUrlPolicy urls;
    private final NexusCheckService checks;
    private final DependencyGuard guard;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    NexusService(NexusStore store, EncryptionService encryption, NexusUrlPolicy urls, NexusCheckService checks,
                 DependencyGuard guard, JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.store = store;
        this.encryption = encryption;
        this.urls = urls;
        this.checks = checks;
        this.guard = guard;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setTimeout(10);
    }

    List<Connection> connections(boolean archived) {
        return store.connections(archived);
    }

    Connection connection(UUID id) {
        return store.connectionView(id).orElseThrow(() -> missing("NEXUS_CONNECTION_NOT_FOUND", "Nexus connection was not found."));
    }

    List<Repository> repositories(UUID id, boolean archived) {
        connection(id);
        return store.repositories(id, archived);
    }

    Connection create(UUID operation, String rawName, String rawUrl, String rawDescription, Token token) {
        return operation(operation, () -> {
            String name = required(rawName, "name", 150);
            String description = description(rawDescription);
            URI url = url(rawUrl);
            UUID id = UUID.randomUUID();
            var verified = verifyNewToken(id, url, token);
            return write(operation, id, () -> {
                store.create(id, name, url.toASCIIString(), description, verified.payload(), verified.result());
                return connection(id);
            });
        });
    }

    Connection edit(UUID operation, UUID id, String expectedVersion, String rawName, String rawDescription, Token token) {
        return operation(operation, () -> {
            String name = required(rawName, "name", 150);
            String description = description(rawDescription);
            Connection original = connection(id);
            requireVersion(original, expectedVersion);
            VerifiedToken verified = token == null ? null : verifyNewToken(id, URI.create(original.url()), token);
            return write(operation, id, () -> {
                var current = activeConnection(id, true);
                requireVersion(current.view(), expectedVersion);
                store.update(id, name, description);
                if (verified != null) {
                    store.replaceCredentials(id, verified.payload(), verified.result());
                }
                return connection(id);
            });
        });
    }

    Repository register(UUID operation, UUID connection, String rawName, RepositoryType type) {
        return operation(operation, () -> {
            String name = required(rawName, "repositoryName", 255);
            if (type == null) {
                throw NexusProblem.invalid("type", "Choose SNAPSHOT or RELEASE.");
            }
            StoredConnection snapshot = activeConnection(connection, false);
            rejectActiveDuplicate(connection, name);
            CheckResult result = remoteCheck(snapshot, name);
            requireSuccessful(result);
            return tx(() -> {
                var current = activeConnection(connection, true);
                requireCredentialsRevision(snapshot, current);
                rejectActiveDuplicate(connection, name);
                UUID id = store.register(connection, name, type, result);
                complete(operation, id);
                return store.repository(connection, id, false).orElseThrow();
            });
        });
    }

    void archiveConnection(UUID operation, UUID connection, String version, Set<UUID> confirmedRepositories) {
        operation(operation, () -> write(operation, connection, () -> {
            var parent = activeConnection(connection, true);
            requireVersion(parent.view(), version);
            var active = store.lockActiveRepositories(connection);
            if (confirmedRepositories == null
                    || !confirmedRepositories.equals(Set.copyOf(active.stream().map(Repository::id).toList()))) {
                throw NexusProblem.conflict("REPOSITORY_LIST_CHANGED", "Refresh and confirm the current repositories before archiving.");
            }
            var references = new ArrayList<>(guard.activeReferences(new Target(Kind.NEXUS_CONNECTION, connection)));
            active.forEach(repository -> references.addAll(guard.activeReferences(new Target(Kind.NEXUS_REPOSITORY, repository.id()))));
            requireNoDependencies(references);
            store.archiveConnection(connection);
            return connection(connection);
        }));
    }

    void archiveRepository(UUID operation, UUID connection, UUID repository) {
        operation(operation, () -> write(operation, repository, () -> {
            lockActiveRepositoryForDependency(connection, repository);
            requireNoDependencies(guard.activeReferences(new Target(Kind.NEXUS_REPOSITORY, repository)));
            store.archiveRepository(repository);
            return repository;
        }));
    }

    /**
     * Call inside the same transaction that creates an active dependency.
     * Always lock a parent before its repositories, and siblings by ascending database UUID order.
     */
    public void lockActiveRepositoryForDependency(UUID connection, UUID repository) {
        lockActiveConnectionForDependency(connection);
        requireActive(repository(connection, repository, true).active());
    }

    public void lockActiveConnectionForDependency(UUID connection) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("An active dependency requires a transaction.");
        }
        activeConnection(connection, true);
    }

    public CheckResult check(UUID connection, UUID repository) {
        CheckTicket ticket = tx(() -> {
            var parent = activeConnection(connection, true);
            String name = null;
            if (repository != null) {
                var child = repository(connection, repository, true);
                requireActive(child.active());
                name = child.name();
            }
            return new CheckTicket(parent, name, store.beginCheck(repository == null ? connection : repository, repository != null));
        });
        CheckResult result = remoteCheck(ticket.parent(), ticket.repository());
        tx(() -> {
            var current = store.connection(connection, true).orElseThrow();
            if (current.view().active() && current.credentialsRevision() == ticket.parent().credentialsRevision()) {
                store.finishCheck(repository == null ? connection : repository, repository != null, ticket.order(), result);
            }
            return null;
        });
        return result;
    }

    Receipt resolveReceipt(UUID id) {
        return tx(() -> {
            store.fenceUnstartedOperation(id);
            return receipt(id);
        });
    }

    Receipt receipt(UUID id) {
        return store.operation(id).orElse(new Receipt("UNKNOWN", null));
    }

    private VerifiedToken verifyNewToken(UUID id, URI url, Token token) {
        byte[] raw = tokenBytes(token);
        try {
            Payload encrypted = encryption.encrypt(raw, context(id));
            CheckResult result = checks.checkConnection(checkCredentials(url, raw));
            requireSuccessful(result);
            return new VerifiedToken(encrypted, result);
        } catch (EncryptionService.Unavailable ignored) {
            throw new NexusProblem(HttpStatus.SERVICE_UNAVAILABLE, "ENCRYPTION_KEY_UNAVAILABLE", "The active encryption key is unavailable.");
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    private CheckResult remoteCheck(StoredConnection connection, String name) {
        try {
            byte[] raw = encryption.decrypt(connection.payload(), context(connection.view().id()));
            try {
                var credentials = checkCredentials(URI.create(connection.view().url()), raw);
                return name == null ? checks.checkConnection(credentials) : checks.checkResource(credentials, name);
            } finally {
                Arrays.fill(raw, (byte) 0);
            }
        } catch (EncryptionService.Unavailable ignored) {
            return NexusCheckService.degraded("CREDENTIALS_UNAVAILABLE");
        }
    }

    static byte[] context(UUID id) {
        return ("nexus_connection:" + id).getBytes(StandardCharsets.US_ASCII);
    }

    private static NexusCheckService.Connection checkCredentials(URI url, byte[] raw) {
        return new NexusCheckService.Connection(url, "Basic " + Base64.getEncoder().encodeToString(raw));
    }

    private static byte[] tokenBytes(Token token) {
        String username = token == null ? null : token.username();
        String passcode = token == null ? null : token.passcode();
        validateTokenPart(username, "username");
        validateTokenPart(passcode, "passcode");
        if (username.contains(":")) {
            throw NexusProblem.invalid("username", "The Token Username cannot contain a colon.");
        }
        return (username + ":" + passcode).getBytes(StandardCharsets.UTF_8);
    }

    private static void validateTokenPart(String value, String field) {
        if (value == null || value.isBlank() || value.length() > 4096 || value.chars().anyMatch(Character::isISOControl)) {
            throw NexusProblem.invalid(field, "Enter a valid User Token value.");
        }
    }

    private URI url(String value) {
        try {
            URI normalized = urls.normalize(required(value, "url", 2048));
            if (normalized.toASCIIString().length() > 2048) {
                throw new IllegalArgumentException("Nexus URL is too long.");
            }
            return normalized;
        } catch (IllegalArgumentException failure) {
            throw NexusProblem.invalid("url", failure.getMessage());
        }
    }

    private static String required(String value, String field, int limit) {
        if (value == null || value.isBlank() || value.strip().length() > limit
                || value.chars().anyMatch(Character::isISOControl)) {
            throw NexusProblem.invalid(field, "Enter a non-empty value of at most " + limit + " characters.");
        }
        return value.strip();
    }

    private static String description(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (value.strip().length() > 2000 || value.indexOf(0) >= 0) {
            throw NexusProblem.invalid("description", "Enter a description of at most 2000 characters.");
        }
        return value.strip();
    }

    private StoredConnection activeConnection(UUID id, boolean lock) {
        var connection = store.connection(id, lock)
                .orElseThrow(() -> missing("NEXUS_CONNECTION_NOT_FOUND", "Nexus connection was not found."));
        requireActive(connection.view().active());
        return connection;
    }

    private Repository repository(UUID parent, UUID id, boolean lock) {
        return store.repository(parent, id, lock)
                .orElseThrow(() -> missing("NEXUS_REPOSITORY_NOT_FOUND", "Nexus repository was not found."));
    }

    private void rejectActiveDuplicate(UUID connection, String name) {
        if (store.activeRepositoryNamed(connection, name)) {
            throw NexusProblem.conflict("NEXUS_REPOSITORY_EXISTS", "An active repository with that name already exists.");
        }
    }

    private static void requireActive(boolean active) {
        if (!active) {
            throw NexusProblem.conflict("NEXUS_INACTIVE", "The Nexus entity is archived.");
        }
    }

    private static void requireVersion(Connection connection, String expected) {
        if (expected == null || !expected.matches("0|[1-9][0-9]{0,18}")) {
            throw NexusProblem.invalid("expectedVersion", "Provide a valid version.");
        }
        if (!connection.version().equals(expected)) {
            throw NexusProblem.conflict("VERSION_CONFLICT", "The Nexus connection changed. Review the current configuration.");
        }
        requireActive(connection.active());
    }

    private static void requireCredentialsRevision(StoredConnection snapshot, StoredConnection current) {
        if (snapshot.credentialsRevision() != current.credentialsRevision()) {
            throw NexusProblem.conflict("VERSION_CONFLICT", "Nexus credentials changed. Check the repository again.");
        }
    }

    private static void requireSuccessful(CheckResult result) {
        if (result.status() != CheckResult.Status.SUCCESS) {
            boolean unavailable = result.status() == CheckResult.Status.UNREACHABLE
                    || Set.of("CREDENTIALS_UNAVAILABLE", "NEXUS_THROTTLED").contains(result.errorCode());
            throw new NexusProblem(unavailable ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.UNPROCESSABLE_ENTITY,
                    result.errorCode(), result.message());
        }
    }

    private static void requireNoDependencies(List<DependencyGuard.Reference> references) {
        if (!references.isEmpty()) {
            throw new NexusProblem(HttpStatus.CONFLICT, "ACTIVE_DEPENDENCIES", "Active dependencies block archiving.",
                    null, references.stream().distinct().toList());
        }
    }

    private static NexusProblem missing(String code, String message) {
        return new NexusProblem(HttpStatus.NOT_FOUND, code, message);
    }

    private <T> T operation(UUID id, Supplier<T> action) {
        UUID operation = id;
        if (operation != null && !store.beginOperation(operation)) {
            throw NexusProblem.conflict("OPERATION_EXISTS", "This operation ID was already used. Check its result.");
        }
        try {
            return action.get();
        } catch (RuntimeException failure) {
            if (operation != null) {
                try {
                    store.rejectOperation(operation);
                } catch (RuntimeException ignored) {
                    // The receipt expires if the database is unavailable.
                }
            }
            throw failure;
        }
    }

    private <T> T write(UUID operation, UUID resource, Supplier<T> action) {
        return tx(() -> {
            T result = action.get();
            complete(operation, resource);
            return result;
        });
    }

    private void complete(UUID operation, UUID resource) {
        if (operation != null && !store.completeOperation(operation, resource)) {
            throw NexusProblem.conflict("OPERATION_EXPIRED", "The operation expired before it could be committed.");
        }
    }

    private <T> T tx(Supplier<T> action) {
        return transaction.execute(scope -> {
            jdbc.execute("SET LOCAL lock_timeout = '3s'");
            return action.get();
        });
    }

    record Token(String username, String passcode) {
        @Override public String toString() {
            return "Nexus User Token [redacted]";
        }
    }

    private record VerifiedToken(Payload payload, CheckResult result) {}
    private record CheckTicket(StoredConnection parent, String repository, long order) {}
}
