package io.github.dvdav.deploymentsystem.environment;

import java.util.UUID;
import java.util.function.Supplier;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class EnvironmentOperations {

    private final EnvironmentRepository repository;
    private final ObjectMapper json;
    private final ObjectProvider<HttpServletRequest> request;
    private final TransactionTemplate transaction;

    EnvironmentOperations(EnvironmentRepository repository, ObjectMapper json, ObjectProvider<HttpServletRequest> request,
                          PlatformTransactionManager manager,
                          @Value("${deployment.environment.transaction-timeout-seconds}") int seconds) {
        this.repository = repository;
        this.json = json;
        this.request = request;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setTimeout(seconds);
    }

    <T> ResponseEntity<T> write(Supplier<ResponseEntity<T>> action) {
        String key = request.getObject().getHeader("X-Operation-Id");
        if (key == null) {
            return action.get();
        }
        UUID id = parseOperationId(key);
        return transaction.execute(tx -> {
            if (!repository.reserveOperation(id)) {
                throw new EnvironmentService.Conflict("OPERATION_USED", "Check the operation result.", null);
            }
            var result = action.get();
            saveOperationResult(id, result);
            return result;
        });
    }

    OperationReceipt resolve(UUID id) {
        // The unique key waits for an in-flight writer. If resolution wins, the original
        // delayed request cannot subsequently apply a change with this ID.
        return transaction.execute(tx -> {
            repository.reserveOperation(id);
            return repository.findOperationResult(id);
        });
    }

    private static UUID parseOperationId(String key) {
        try {
            return UUID.fromString(key);
        } catch (IllegalArgumentException ex) {
            throw new EnvironmentService.InvalidInput("Invalid operation ID.");
        }
    }

    private void saveOperationResult(UUID id, ResponseEntity<?> result) {
        try {
            repository.saveOperationResult(id, result.getStatusCode().value(), json.writeValueAsString(result.getBody()));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not record operation result.", ex);
        }
    }
}
