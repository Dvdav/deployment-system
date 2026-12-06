package io.github.dvdav.deploymentsystem.externaljob;

import java.time.Instant;
import java.util.UUID;

import io.github.dvdav.deploymentsystem.integration.CheckResult;

public record ExternalJobDefinition(UUID id, UUID connectionId, String externalId, String externalName,
                                    JobType type, boolean active, long version, long typeRevision,
                                    JobType detectedType, Diagnostics diagnostics, Instant lastArchivedAt) {
    public enum JobType { PIPELINE, MULTIBRANCH }

    public record Diagnostics(CheckResult.Status status, String errorCode, Instant checkedAt) {}
}
