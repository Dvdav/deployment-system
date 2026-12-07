package io.github.dvdav.deploymentsystem.jenkins;

import org.springframework.http.HttpStatus;

final class JenkinsProblem extends RuntimeException {
    final HttpStatus status;
    final String code;
    final Object confirmation;

    JenkinsProblem(HttpStatus status, String code, String message) {
        this(status, code, message, null);
    }

    JenkinsProblem(HttpStatus status, String code, String message, Object confirmation) {
        super(message);
        this.status = status;
        this.code = code;
        this.confirmation = confirmation;
    }

    static JenkinsProblem invalid(String message) {
        return new JenkinsProblem(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message);
    }
}
