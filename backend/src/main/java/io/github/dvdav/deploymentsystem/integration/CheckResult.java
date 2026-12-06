package io.github.dvdav.deploymentsystem.integration;

import java.time.Instant;

public record CheckResult(Status status, String errorCode, String message, Instant checkedAt) {
    public enum Status { SUCCESS, DEGRADED, UNREACHABLE }
}
