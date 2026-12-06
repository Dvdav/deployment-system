package io.github.dvdav.deploymentsystem.nexus;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.github.dvdav.deploymentsystem.integration.CheckResult;
import io.github.dvdav.deploymentsystem.security.EncryptionService.Payload;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static io.github.dvdav.deploymentsystem.nexus.NexusModels.*;

@org.springframework.stereotype.Repository
class NexusStore {
    private static final String DIAGNOSTICS = """
            verification_status = ?, check_status = ?, last_checked_at = ?, last_check_error_code = ?
            """;
    private static final String CONNECTION_VIEW = """
            id, name, url, description, status, version, verification_status, check_status,
            last_checked_at, last_check_error_code, created_at, updated_at, deactivated_at
            """;
    private static final RowMapper<Repository> RESOURCE = (row, index) -> new Repository(
            row.getObject("id", UUID.class), row.getObject("nexus_connection_id", UUID.class), row.getString("name"),
            RepositoryType.valueOf(row.getString("type")), row.getString("status"), diagnostics(row),
            instant(row, "created_at"), instant(row, "updated_at"), instant(row, "archived_at"));
    private final JdbcTemplate jdbc;
    private final long operationLeaseMillis;

    NexusStore(JdbcTemplate jdbc, @Value("${ds.nexus.total-timeout:30s}") Duration checkTimeout) {
        this.jdbc = jdbc;
        this.operationLeaseMillis = checkTimeout.plusMinutes(1).toMillis();
    }

    List<Connection> connections(boolean archived) {
        return jdbc.query("SELECT " + CONNECTION_VIEW + """
                FROM nexus_connection WHERE ? OR status = 'ACTIVE' ORDER BY status, lower(name), name, id
                """, (row, index) -> connectionView(row), archived);
    }

    Optional<Connection> connectionView(UUID id) {
        return jdbc.query("SELECT " + CONNECTION_VIEW + " FROM nexus_connection WHERE id = ?",
                (row, index) -> connectionView(row), id).stream().findFirst();
    }

    Optional<StoredConnection> connection(UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM nexus_connection WHERE id = ?" + (lock ? " FOR UPDATE" : ""),
                (row, i) -> new StoredConnection(connectionView(row), payload(row),
                        row.getLong("credentials_revision")), id).stream().findFirst();
    }

    private static Connection connectionView(ResultSet row) throws SQLException {
        return new Connection(row.getObject("id", UUID.class), row.getString("name"), row.getString("url"),
                row.getString("description"), row.getString("status"), row.getString("version"),
                diagnostics(row), instant(row, "created_at"), instant(row, "updated_at"), instant(row, "deactivated_at"));
    }

    List<Repository> repositories(UUID connection, boolean archived) {
        return jdbc.query("""
                SELECT * FROM nexus_repository WHERE nexus_connection_id = ? AND (? OR status = 'ACTIVE')
                ORDER BY status, lower(name), name, id
                """, RESOURCE, connection, archived);
    }

    List<Repository> lockActiveRepositories(UUID connection) {
        return jdbc.query("""
                SELECT * FROM nexus_repository WHERE nexus_connection_id = ? AND status = 'ACTIVE' ORDER BY id FOR UPDATE
                """, RESOURCE, connection);
    }

    Optional<Repository> repository(UUID connection, UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM nexus_repository WHERE nexus_connection_id = ? AND id = ?"
                + (lock ? " FOR UPDATE" : ""), RESOURCE, connection, id).stream().findFirst();
    }

    void create(UUID id, String name, String url, String description, Payload payload, CheckResult result) {
        jdbc.update("""
                INSERT INTO nexus_connection (id, name, url, description, ciphertext, nonce, key_id,
                    verification_status, check_status, last_checked_at, check_order)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'VERIFIED', 'SUCCESS', ?, nextval('nexus_check_order'))
                """, id, name, url, description, payload.ciphertext(), payload.nonce(), payload.keyId(), timestamp(result.checkedAt()));
    }

    void update(UUID id, String name, String description) {
        jdbc.update("""
                UPDATE nexus_connection SET name = ?, description = ?, updated_at = now(), version = version + 1
                WHERE id = ?
                """, name, description, id);
    }

    void replaceCredentials(UUID id, Payload payload, CheckResult result) {
        jdbc.update("""
                UPDATE nexus_connection SET ciphertext = ?, nonce = ?, key_id = ?, credentials_revision = credentials_revision + 1,
                    verification_status = 'VERIFIED', check_status = 'SUCCESS', last_checked_at = ?, last_check_error_code = NULL,
                    check_order = nextval('nexus_check_order') WHERE id = ?
                """, payload.ciphertext(), payload.nonce(), payload.keyId(), timestamp(result.checkedAt()), id);
        jdbc.update("""
                UPDATE nexus_repository SET verification_status = 'NOT_VERIFIED', check_status = NULL,
                    last_checked_at = NULL, last_check_error_code = NULL, check_started_at = NULL,
                    check_order = nextval('nexus_check_order')
                WHERE nexus_connection_id = ? AND status = 'ACTIVE'
                """, id);
    }

    UUID register(UUID connection, String name, RepositoryType type, CheckResult result) {
        return jdbc.queryForObject("""
                INSERT INTO nexus_repository (id, nexus_connection_id, name, type, verification_status, check_status,
                    last_checked_at, check_order)
                VALUES (?, ?, ?, ?, 'VERIFIED', 'SUCCESS', ?, nextval('nexus_check_order'))
                ON CONFLICT (nexus_connection_id, name, type) DO UPDATE SET status = 'ACTIVE', archived_at = NULL,
                    updated_at = now(), verification_status = 'VERIFIED', check_status = 'SUCCESS',
                    last_checked_at = excluded.last_checked_at, last_check_error_code = NULL, check_order = excluded.check_order
                WHERE nexus_repository.status = 'INACTIVE' RETURNING id
                """, UUID.class, UUID.randomUUID(), connection, name, type.name(), timestamp(result.checkedAt()));
    }

    boolean activeRepositoryNamed(UUID connection, String name) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM nexus_repository WHERE nexus_connection_id = ? AND name = ? AND status = 'ACTIVE')
                """, Boolean.class, connection, name));
    }

    void archiveConnection(UUID connection) {
        jdbc.update("""
                UPDATE nexus_repository SET status = 'INACTIVE', archived_at = now(), updated_at = now()
                WHERE nexus_connection_id = ? AND status = 'ACTIVE'
                """, connection);
        jdbc.update("""
                UPDATE nexus_connection SET status = 'INACTIVE', deactivated_at = now(), updated_at = now(), version = version + 1
                WHERE id = ?
                """, connection);
    }

    void archiveRepository(UUID repository) {
        jdbc.update("UPDATE nexus_repository SET status = 'INACTIVE', archived_at = now(), updated_at = now() WHERE id = ?",
                repository);
    }

    long beginCheck(UUID id, boolean resource) {
        String table = resource ? "nexus_repository" : "nexus_connection";
        return jdbc.queryForObject("UPDATE " + table
                + " SET check_order = nextval('nexus_check_order'), check_started_at = clock_timestamp()"
                + " WHERE id = ? RETURNING check_order", Long.class, id);
    }

    boolean finishCheck(UUID id, boolean resource, long order, CheckResult result) {
        String table = resource ? "nexus_repository" : "nexus_connection";
        return jdbc.update("UPDATE " + table + " SET " + DIAGNOSTICS + " WHERE id = ? AND check_order = ? AND status = 'ACTIVE'",
                result.status() == CheckResult.Status.SUCCESS ? "VERIFIED" : "CHECK_FAILED", result.status().name(),
                timestamp(result.checkedAt()), result.errorCode(), id, order) == 1;
    }

    boolean beginOperation(UUID id) {
        return jdbc.update("""
                INSERT INTO nexus_operation (id, status, expires_at)
                VALUES (?, 'PENDING', clock_timestamp() + (? * interval '1 millisecond'))
                ON CONFLICT DO NOTHING
                """, id, operationLeaseMillis) == 1;
    }

    boolean completeOperation(UUID id, UUID resource) {
        return jdbc.update("""
                UPDATE nexus_operation SET status = 'COMMITTED', resource_id = ?
                WHERE id = ? AND status = 'PENDING' AND expires_at > clock_timestamp()
                """, resource, id) == 1;
    }

    void rejectOperation(UUID id) {
        jdbc.update("UPDATE nexus_operation SET status = 'REJECTED' WHERE id = ? AND status = 'PENDING'", id);
    }

    void fenceUnstartedOperation(UUID id) {
        jdbc.update("INSERT INTO nexus_operation (id, status) VALUES (?, 'REJECTED') ON CONFLICT DO NOTHING", id);
    }

    Optional<Receipt> operation(UUID id) {
        jdbc.update("""
                UPDATE nexus_operation SET status = 'REJECTED'
                WHERE id = ? AND status = 'PENDING' AND expires_at <= clock_timestamp()
                """, id);
        return jdbc.query("SELECT status, resource_id FROM nexus_operation WHERE id = ?",
                (row, index) -> new Receipt(row.getString("status"), row.getObject("resource_id", UUID.class)), id)
                .stream().findFirst();
    }

    private static Payload payload(ResultSet row) throws SQLException {
        return new Payload(row.getString("key_id"), row.getBytes("nonce"), row.getBytes("ciphertext"));
    }

    private static Diagnostics diagnostics(ResultSet row) throws SQLException {
        String status = row.getString("check_status");
        return new Diagnostics(row.getString("verification_status"),
                status == null ? null : CheckResult.Status.valueOf(status), row.getString("last_check_error_code"),
                instant(row, "last_checked_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static java.sql.Timestamp timestamp(Instant value) {
        return java.sql.Timestamp.from(value);
    }
}
