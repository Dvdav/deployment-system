package io.github.dvdav.deploymentsystem.nexus;

import java.net.URI;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = NexusController.class)
class NexusErrorAdvice {
    @ExceptionHandler(NexusProblem.class)
    ProblemDetail expected(NexusProblem error) {
        var problem = problem(error.status, error.code, error.getMessage());
        if (error.field != null) {
            problem.setProperty("field", error.field);
        }
        if (!error.dependencies.isEmpty()) {
            problem.setProperty("dependencies", error.dependencies);
        }
        return problem;
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            ServletRequestBindingException.class})
    ProblemDetail invalid() {
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid request body or parameter.");
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ProblemDetail duplicate(DuplicateKeyException error) {
        String cause = error.getMostSpecificCause().getMessage();
        if (cause != null) {
            if (cause.contains("constraint \"nexus_connection_active_url\"")) {
                return problem(HttpStatus.CONFLICT, "NEXUS_URL_EXISTS", "An active connection with this URL already exists.");
            }
            if (cause.contains("constraint \"nexus_connection_active_name\"")) {
                return problem(HttpStatus.CONFLICT, "NEXUS_NAME_EXISTS", "An active connection with this name already exists.");
            }
            if (cause.contains("constraint \"nexus_repository_active_name\"")) {
                return problem(HttpStatus.CONFLICT, "NEXUS_REPOSITORY_EXISTS", "An active repository with that name already exists.");
            }
        }
        return problem(HttpStatus.CONFLICT, "NEXUS_DUPLICATE", "This Nexus entity already exists.");
    }

    @ExceptionHandler({PessimisticLockingFailureException.class, QueryTimeoutException.class, TransactionTimedOutException.class})
    ProblemDetail busy() {
        return problem(HttpStatus.CONFLICT, "RESOURCE_BUSY", "The Nexus entity is busy. Review its current state before retrying.");
    }

    @ExceptionHandler(UncategorizedSQLException.class)
    ProblemDetail database(UncategorizedSQLException failure) {
        String state = failure.getSQLException().getSQLState();
        if ("55P03".equals(state) || "40P01".equals(state) || "57014".equals(state)) {
            return busy();
        }
        return internal();
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, RuntimeException.class})
    ProblemDetail internal() {
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "The Nexus operation could not be completed.");
    }

    private ProblemDetail problem(HttpStatus status, String code, String message) {
        var value = ProblemDetail.forStatusAndDetail(status, message);
        value.setType(URI.create("urn:ds:error:" + code));
        value.setProperty("code", code);
        value.setProperty("correlationId", UUID.randomUUID().toString());
        return value;
    }
}
