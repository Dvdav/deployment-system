package io.github.dvdav.deploymentsystem.nexus;

import java.util.List;

import io.github.dvdav.deploymentsystem.integration.DependencyGuard.Reference;
import org.springframework.http.HttpStatus;

final class NexusProblem extends RuntimeException {
    final HttpStatus status;
    final String code;
    final String field;
    final List<Reference> dependencies;

    NexusProblem(HttpStatus status, String code, String message) {
        this(status, code, message, null, List.of());
    }

    NexusProblem(HttpStatus status, String code, String message, String field, List<Reference> dependencies) {
        super(message);
        this.status = status;
        this.code = code;
        this.field = field;
        this.dependencies = dependencies;
    }

    static NexusProblem invalid(String field, String message) {
        return new NexusProblem(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message, field, List.of());
    }

    static NexusProblem conflict(String code, String message) {
        return new NexusProblem(HttpStatus.CONFLICT, code, message);
    }
}
