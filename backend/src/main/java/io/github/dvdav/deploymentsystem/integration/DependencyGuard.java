package io.github.dvdav.deploymentsystem.integration;

import java.util.UUID;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class DependencyGuard {
    private final List<Lookup> lookups;

    public DependencyGuard(List<Lookup> lookups) {
        this.lookups = lookups;
    }

    public List<Reference> activeReferences(Target target) {
        return lookups.stream().flatMap(lookup -> lookup.activeReferences(target).stream()).distinct().toList();
    }

    public enum Kind { NEXUS_CONNECTION, NEXUS_REPOSITORY, EXTERNAL_JOB_CONNECTION, EXTERNAL_JOB_DEFINITION }

    public record Target(Kind kind, UUID id) {}
    public record Reference(String type, UUID id, String name) {}

    public interface Lookup {
        List<Reference> activeReferences(Target target);
    }
}
