package io.github.dvdav.deploymentsystem.integration;

import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

public final class IntegrationProblems {
    private IntegrationProblems() {}

    public static ProblemDetail response(HttpStatus status, String code, String message) {
        var problem = ProblemDetail.forStatusAndDetail(status, message);
        problem.setType(URI.create("urn:ds:error:" + code));
        problem.setProperty("code", code);
        problem.setProperty("correlationId", UUID.randomUUID().toString());
        return problem;
    }
}
