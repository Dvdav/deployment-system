package io.github.dvdav.deploymentsystem.environment;

import java.util.UUID;

public record Environment(UUID id, String name, Group environmentGroup, Status status, int sortOrder, long version) {
    public enum Group { DEVELOPMENT, TESTING, PRODUCTION }

    public enum Status { ACTIVE, ARCHIVED }

    public record Host(UUID id, String name) {}
}
