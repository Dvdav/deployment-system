package io.github.dvdav.deploymentsystem.environment;

import java.util.UUID;
import java.util.function.Supplier;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class EnvironmentOperations {
    record Receipt(int status, String response) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ObjectProvider<HttpServletRequest> request;
    private final TransactionTemplate transaction;

    EnvironmentOperations(JdbcTemplate jdbc, ObjectMapper json, ObjectProvider<HttpServletRequest> request,
                          PlatformTransactionManager manager,
                          @Value("${deployment.environment.transaction-timeout-seconds}") int seconds) {
        this.jdbc = jdbc;
        this.json = json;
        this.request = request;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setTimeout(seconds);
    }

    ResponseEntity<?> write(Supplier<ResponseEntity<?>> action) {
        String key = request.getObject().getHeader("X-Operation-Id");
        if (key == null) return action.get();
        UUID id;
        try {
            id = UUID.fromString(key);
        } catch (IllegalArgumentException ex) {
            throw new EnvironmentWrites.InvalidInput("Invalid operation ID.");
        }
        return transaction.execute(tx -> {
            if (!reserve(id)) throw new EnvironmentWrites.Conflict("OPERATION_USED", "Check the operation result.", null);
            var result = action.get();
            try {
                jdbc.update("UPDATE environment_operation SET status = ?, response = ? WHERE id = ?",
                        result.getStatusCode().value(), json.writeValueAsString(result.getBody()), id);
            } catch (JsonProcessingException ex) {
                throw new IllegalStateException("Could not record operation result.", ex);
            }
            return result;
        });
    }

    Receipt resolve(UUID id) {
        // The unique key waits for an in-flight writer. If resolution wins, the original
        // delayed request cannot subsequently apply a change with this ID.
        return transaction.execute(tx -> {
            reserve(id);
            return jdbc.queryForObject("SELECT status, response FROM environment_operation WHERE id = ?",
                    (row, index) -> new Receipt(row.getInt(1), row.getString(2)), id);
        });
    }

    private boolean reserve(UUID id) {
        return jdbc.update("INSERT INTO environment_operation VALUES (?, 0, '') ON CONFLICT DO NOTHING", id) == 1;
    }
}
