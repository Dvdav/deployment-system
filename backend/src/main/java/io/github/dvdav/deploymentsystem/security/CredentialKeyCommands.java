package io.github.dvdav.deploymentsystem.security;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;

import io.github.dvdav.deploymentsystem.security.EncryptionService.Payload;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class CredentialKeyCommands {
    private static final long ROTATION_LOCK = 0x44534e455855534cL;
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final EncryptionService encryption;
    private final TransactionTemplate transaction;

    public CredentialKeyCommands(DataSource source, JdbcTemplate jdbc, EncryptionService encryption, PlatformTransactionManager transactions) {
        this.source = source;
        this.jdbc = jdbc;
        this.encryption = encryption;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setTimeout(10);
    }

    public int run(List<String> arguments) {
        return switch (arguments) {
            case List<String> options when options.equals(List.of("status")) -> status();
            case List<String> options when options.equals(List.of("verify")) -> process(false, false);
            case List<String> options when options.equals(List.of("rotate", "--dry-run")) -> process(true, true);
            case List<String> options when options.equals(List.of("rotate")) -> process(true, false);
            default -> {
                System.err.println("Usage: keys status | keys verify | keys rotate [--dry-run]");
                yield 2;
            }
        };
    }

    private int status() {
        jdbc.query("""
                SELECT key_id, count(*) FROM (
                    SELECT key_id FROM nexus_connection UNION ALL SELECT key_id FROM external_job_connection
                ) configured_keys GROUP BY key_id ORDER BY key_id
                """, rows -> {
            String id = rows.getString(1);
            System.out.printf("key=%s records=%d%n", id.matches("[A-Za-z0-9._-]{1,80}") ? id : "[invalid]", rows.getLong(2));
        });
        return 0;
    }

    private int process(boolean rotate, boolean dryRun) {
        String active = rotate ? encryption.requireActiveKey() : null;
        try (Connection lock = source.getConnection()) {
            if (!lock(lock, "SELECT pg_try_advisory_lock(?)")) {
                System.err.println("Another key command is running.");
                return 1;
            }
            try {
                int updated = 0;
                int verified = 0;
                int failed = 0;
                for (CredentialTable table : CredentialTable.values()) {
                    for (UUID id : jdbc.queryForList("SELECT id FROM " + table.sqlName + " ORDER BY id", UUID.class)) {
                        try {
                            boolean changed = Boolean.TRUE.equals(transaction.execute(scope -> processRecord(table, id, active, dryRun)));
                            updated += changed ? 1 : 0;
                            verified += changed ? 0 : 1;
                        } catch (RuntimeException ignored) {
                            failed++;
                        }
                    }
                }
                System.out.printf("verified=%d rotated=%d failed=%d%n", verified, updated, failed);
                return failed == 0 ? 0 : 1;
            } finally {
                lock(lock, "SELECT pg_advisory_unlock(?)");
            }
        } catch (SQLException ignored) {
            System.err.println("The database lock could not be acquired or released.");
            return 1;
        }
    }

    private boolean processRecord(CredentialTable table, UUID id, String active, boolean dryRun) {
        jdbc.execute("SET LOCAL lock_timeout = '3s'");
        Payload payload = jdbc.queryForObject("SELECT key_id, nonce, ciphertext FROM " + table.sqlName + " WHERE id = ? FOR UPDATE",
                (row, index) -> new Payload(row.getString("key_id"), row.getBytes("nonce"), row.getBytes("ciphertext")), id);
        if (!dryRun && payload.keyId().equals(active)) {
            return false;
        }
        byte[] context = EncryptionService.credentialContext(table.sqlName, id);
        byte[] raw = encryption.decrypt(payload, context);
        try {
            if (active == null || dryRun) {
                return false;
            }
            Payload rotated = encryption.encrypt(raw, context);
            jdbc.update("UPDATE " + table.sqlName + " SET key_id = ?, nonce = ?, ciphertext = ? WHERE id = ?",
                    rotated.keyId(), rotated.nonce(), rotated.ciphertext(), id);
            return true;
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    private enum CredentialTable {
        NEXUS("nexus_connection"), EXTERNAL_JOB("external_job_connection");

        final String sqlName;

        CredentialTable(String sqlName) {
            this.sqlName = sqlName;
        }
    }

    private boolean lock(Connection connection, String sql) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(sql)) {
            query.setLong(1, ROTATION_LOCK);
            try (var row = query.executeQuery()) {
                return row.next() && row.getBoolean(1);
            }
        }
    }
}
