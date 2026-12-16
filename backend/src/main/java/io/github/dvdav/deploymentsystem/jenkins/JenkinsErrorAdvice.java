package io.github.dvdav.deploymentsystem.jenkins;

import io.github.dvdav.deploymentsystem.externaljob.ExternalJobCatalog;
import io.github.dvdav.deploymentsystem.integration.IntegrationProblems;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = JenkinsController.class)
class JenkinsErrorAdvice {
    @ExceptionHandler(JenkinsProblem.class)
    ProblemDetail expected(JenkinsProblem failure) {
        var result = IntegrationProblems.response(failure.status, failure.code, failure.getMessage());
        if (failure.confirmation != null) {
            result.setProperty("confirmation", failure.confirmation);
        }
        return result;
    }

    @ExceptionHandler(ExternalJobCatalog.Conflict.class)
    ProblemDetail conflict(ExternalJobCatalog.Conflict failure) {
        var result = IntegrationProblems.response(failure.code().endsWith("_NOT_FOUND") ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT,
                failure.code(), failure.getMessage());
        if (!failure.dependencies().isEmpty()) {
            result.setProperty("dependencies", failure.dependencies());
        }
        return result;
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ProblemDetail duplicate(DuplicateKeyException failure) {
        String message = failure.getMostSpecificCause().getMessage();
        if (message != null && message.contains("constraint \"external_job_connection_active_url\"")) {
            return IntegrationProblems.response(HttpStatus.CONFLICT, "JENKINS_URL_EXISTS", "An active connection already uses this Jenkins URL.");
        }
        if (message != null && message.contains("constraint \"external_job_connection_active_name\"")) {
            return IntegrationProblems.response(HttpStatus.CONFLICT, "JENKINS_NAME_EXISTS", "An active connection already uses this name.");
        }
        return IntegrationProblems.response(HttpStatus.CONFLICT, "EXTERNAL_JOB_EXISTS", "This Jenkins job or connection already exists.");
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            ServletRequestBindingException.class, IllegalArgumentException.class})
    ProblemDetail invalid() {
        return IntegrationProblems.response(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid Jenkins request body or parameter.");
    }

    @ExceptionHandler({PessimisticLockingFailureException.class, QueryTimeoutException.class, TransactionTimedOutException.class})
    ProblemDetail busy() {
        return IntegrationProblems.response(HttpStatus.CONFLICT, "RESOURCE_BUSY", "The Jenkins catalog is busy. Review its current state before retrying.");
    }

    @ExceptionHandler(UncategorizedSQLException.class)
    ProblemDetail database(UncategorizedSQLException failure) {
        String state = failure.getSQLException().getSQLState();
        if ("55P03".equals(state) || "40P01".equals(state) || "57014".equals(state)) {
            return busy();
        }
        return internal();
    }

    @ExceptionHandler(RuntimeException.class)
    ProblemDetail internal() {
        return IntegrationProblems.response(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "The Jenkins operation could not be completed.");
    }
}
