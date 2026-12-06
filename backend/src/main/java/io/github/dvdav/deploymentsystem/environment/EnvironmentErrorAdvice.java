package io.github.dvdav.deploymentsystem.environment;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = EnvironmentController.class)
class EnvironmentErrorAdvice {
    @ExceptionHandler(EnvironmentService.MissingLink.class)
    ProblemDetail missingLink() {
        return problem(HttpStatus.NOT_FOUND, "HOST_LINK_NOT_FOUND", "Host is not linked to this environment.");
    }

    @ExceptionHandler(EnvironmentService.EnvironmentMissing.class)
    ProblemDetail missing() {
        return problem(HttpStatus.NOT_FOUND, "ENVIRONMENT_NOT_FOUND", "Environment not found.");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ProblemDetail invalidParameter(MethodArgumentTypeMismatchException failure) {
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid parameter " + failure.getName() + ".");
    }

    @ExceptionHandler(EnvironmentService.Conflict.class)
    ProblemDetail conflict(EnvironmentService.Conflict failure) {
        var result = problem(HttpStatus.CONFLICT, failure.code, failure.getMessage());
        if (failure.archived != null) {
            result.setProperty("archivedEnvironment", EnvironmentController.Response.from(failure.archived));
        }
        return result;
    }

    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    ProblemDetail duplicate() {
        return problem(HttpStatus.CONFLICT, "ENVIRONMENT_NAME_EXISTS", "Environment name already exists.");
    }

    @ExceptionHandler({org.springframework.dao.CannotAcquireLockException.class,
            org.springframework.transaction.TransactionTimedOutException.class,
            org.springframework.dao.QueryTimeoutException.class})
    ProblemDetail busy() {
        return problem(HttpStatus.CONFLICT, "RESOURCE_BUSY", "Resource is busy. Please try again.");
    }

    @ExceptionHandler(org.springframework.jdbc.UncategorizedSQLException.class)
    ProblemDetail databaseError(org.springframework.jdbc.UncategorizedSQLException failure) {
        String state = failure.getSQLException().getSQLState();
        if ("55P03".equals(state) || "40P01".equals(state) || "57014".equals(state)) {
            return busy();
        }
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Database operation failed.");
    }

    @ExceptionHandler(EnvironmentService.InvalidInput.class)
    ProblemDetail invalid(EnvironmentService.InvalidInput failure) {
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", failure.getMessage());
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    ProblemDetail malformed() {
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid request body.");
    }

    private ProblemDetail problem(HttpStatus status, String code, String message) {
        var problem = ProblemDetail.forStatusAndDetail(status, message);
        problem.setType(URI.create("urn:ds:error:" + code));
        problem.setProperty("code", code);
        problem.setProperty("correlationId", UUID.randomUUID().toString());
        return problem;
    }
}
