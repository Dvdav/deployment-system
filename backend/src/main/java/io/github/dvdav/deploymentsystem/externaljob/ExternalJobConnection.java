package io.github.dvdav.deploymentsystem.externaljob;

import java.time.Instant;
import java.util.UUID;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.github.dvdav.deploymentsystem.security.EncryptionService;

public record ExternalJobConnection(UUID id, String name, String url, String description, boolean active, @JsonSerialize(using = ToStringSerializer.class) long version,
                                    long credentialsRevision, ExternalJobDefinition.Diagnostics diagnostics, Instant archivedAt) {
    public static byte[] credentialContext(UUID id) {
        return EncryptionService.credentialContext("external_job_connection", id);
    }

    /** Internal transport for encrypted credentials. Public catalog reads return the connection record alone. */
    public record Credentials(ExternalJobConnection connection,
                              @com.fasterxml.jackson.annotation.JsonIgnore EncryptionService.Payload encrypted) {}
}
