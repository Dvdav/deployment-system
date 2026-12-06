package io.github.dvdav.deploymentsystem.externaljob;

import java.time.Instant;
import java.util.UUID;
import io.github.dvdav.deploymentsystem.security.EncryptionService;

public record ExternalJobConnection(UUID id, String name, String url, String description, boolean active, long version,
                                    long credentialsRevision, ExternalJobDefinition.Diagnostics diagnostics, Instant archivedAt) {
    public static byte[] credentialContext(UUID id) {
        return ("external_job_connection:" + id).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }

    /** Internal transport for encrypted credentials. Public catalog reads return the connection record alone. */
    public record Credentials(ExternalJobConnection connection,
                              @com.fasterxml.jackson.annotation.JsonIgnore EncryptionService.Payload encrypted) {}
}
