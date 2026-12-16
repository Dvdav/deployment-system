package io.github.dvdav.deploymentsystem.jenkins;

import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class JenkinsWrites {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final long leaseMillis;

    JenkinsWrites(JdbcTemplate jdbc, PlatformTransactionManager transactions, @Value("${ds.jenkins.total-timeout:30s}") Duration timeout) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
        this.tx.setTimeout(10);
        this.leaseMillis = timeout.plusMinutes(1).toMillis();
    }

    <T> T track(UUID id, Supplier<T> action) {
        if (id == null) {
            return action.get();
        }
        if (jdbc.update("""
                INSERT INTO jenkins_operation VALUES (?, 'PENDING', NULL, clock_timestamp() + (? * interval '1 millisecond'))
                ON CONFLICT DO NOTHING
                """, id, leaseMillis) == 0) {
            throw new JenkinsProblem(HttpStatus.CONFLICT, "OPERATION_EXISTS", "Check the result of the original request.");
        }
        try {
            return action.get();
        } catch (RuntimeException failure) {
            try {
                jdbc.update("UPDATE jenkins_operation SET status = 'REJECTED' WHERE id = ? AND status = 'PENDING'", id);
            } catch (RuntimeException ignored) {
                // A failed receipt update will expire and can be resolved later.
            }
            throw failure;
        }
    }

    <T> T commit(UUID id, Supplier<T> write, java.util.function.Function<T, UUID> resourceId) {
        return tx.execute(scope -> {
            jdbc.execute("SET LOCAL lock_timeout = '3s'");
            T value = write.get();
            if (id != null && jdbc.update("""
                    UPDATE jenkins_operation SET status = 'COMMITTED', resource_id = ?
                    WHERE id = ? AND status = 'PENDING' AND expires_at > clock_timestamp()
                    """, resourceId.apply(value), id) == 0) {
                throw new JenkinsProblem(HttpStatus.CONFLICT, "OPERATION_EXPIRED", "The operation expired before it could be committed.");
            }
            return value;
        });
    }

    Receipt resolve(UUID id) {
        return tx.execute(scope -> {
            jdbc.execute("SET LOCAL lock_timeout = '3s'");
            jdbc.update("INSERT INTO jenkins_operation VALUES (?, 'REJECTED', NULL, clock_timestamp()) ON CONFLICT DO NOTHING", id);
            jdbc.update("""
                    UPDATE jenkins_operation SET status = 'REJECTED'
                    WHERE id = ? AND status = 'PENDING' AND expires_at <= clock_timestamp()
                    """, id);
            return jdbc.queryForObject("SELECT status, resource_id FROM jenkins_operation WHERE id = ?",
                    (row, index) -> new Receipt(row.getString("status"), row.getObject("resource_id", UUID.class)), id);
        });
    }

    record Receipt(String status, UUID resourceId) {}
}
