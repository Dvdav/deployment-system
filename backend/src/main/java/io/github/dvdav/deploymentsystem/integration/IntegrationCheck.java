package io.github.dvdav.deploymentsystem.integration;

public interface IntegrationCheck<C, R> {
    CheckResult checkConnection(C connection);
    CheckResult checkResource(C connection, R resource);
}
