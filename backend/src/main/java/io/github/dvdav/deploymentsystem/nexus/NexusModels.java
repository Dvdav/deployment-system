package io.github.dvdav.deploymentsystem.nexus;

import java.time.Instant;
import java.util.UUID;
import io.github.dvdav.deploymentsystem.integration.CheckResult;
import io.github.dvdav.deploymentsystem.security.EncryptionService.Payload;

final class NexusModels {
    private NexusModels() {}

    enum RepositoryType { SNAPSHOT, RELEASE }

    record Diagnostics(String verificationStatus, CheckResult.Status status, String errorCode, Instant checkedAt) {
        @com.fasterxml.jackson.annotation.JsonProperty
        public String message() {
            return status == null ? "This Nexus entity has not been checked." : NexusCheckService.message(errorCode);
        }
    }

    record Connection(UUID id, String name, String url, String description, String status, String version,
                      Diagnostics diagnostics, Instant createdAt, Instant updatedAt, Instant deactivatedAt) {
        boolean active() {
            return status.equals("ACTIVE");
        }
    }

    record Repository(UUID id, UUID connectionId, String name, RepositoryType type, String status,
                      Diagnostics diagnostics, Instant createdAt, Instant updatedAt, Instant archivedAt) {
        boolean active() {
            return status.equals("ACTIVE");
        }
    }

    record StoredConnection(Connection view, Payload payload, long credentialsRevision) {}
    record Receipt(String status, UUID resourceId) {}
}
