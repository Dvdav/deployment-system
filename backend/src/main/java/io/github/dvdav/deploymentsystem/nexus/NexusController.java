package io.github.dvdav.deploymentsystem.nexus;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.dvdav.deploymentsystem.integration.CheckResult;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import static io.github.dvdav.deploymentsystem.nexus.NexusModels.*;

@RestController
@RequestMapping("/api/nexus-connections")
class NexusController {
    private static final String OPERATION = "X-Operation-Id";
    private final NexusService service;

    NexusController(NexusService service) {
        this.service = service;
    }

    @GetMapping
    List<Connection> list(@RequestParam(defaultValue = "false") boolean includeArchived) {
        return service.connections(includeArchived);
    }

    @GetMapping("/{id}")
    Connection get(@PathVariable UUID id) {
        return service.connection(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Connection create(@RequestHeader(name = OPERATION, required = false) UUID operation, @RequestBody Create body) {
        return service.create(operation, body.name(), body.url(), body.description(), body.token());
    }

    @PatchMapping("/{id}")
    Connection edit(@PathVariable UUID id, @RequestHeader(name = OPERATION, required = false) UUID operation,
                    @RequestBody Edit body) {
        if (body.url() != null) {
            throw NexusProblem.invalid("url", "The URL of a saved Nexus connection cannot be changed.");
        }
        return service.edit(operation, id, body.expectedVersion(), body.name(), body.description(), body.token());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archive(@PathVariable UUID id, @RequestHeader(name = OPERATION, required = false) UUID operation,
                 @RequestBody Archive body) {
        service.archiveConnection(operation, id, body.expectedVersion(), body.repositoryIds());
    }

    @PostMapping("/{id}/check")
    CheckResult check(@PathVariable UUID id) {
        return service.check(id, null);
    }

    @GetMapping("/{id}/repositories")
    List<Repository> repositories(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean includeArchived) {
        return service.repositories(id, includeArchived);
    }

    @PostMapping("/{id}/repositories")
    @ResponseStatus(HttpStatus.CREATED)
    Repository register(@PathVariable UUID id, @RequestHeader(name = OPERATION, required = false) UUID operation,
                        @RequestBody Register body) {
        return service.register(operation, id, body.name(), body.type());
    }

    @DeleteMapping("/{id}/repositories/{repository}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archiveRepository(@PathVariable UUID id, @PathVariable UUID repository,
                           @RequestHeader(name = OPERATION, required = false) UUID operation) {
        service.archiveRepository(operation, id, repository);
    }

    @PostMapping("/{id}/repositories/{repository}/check")
    CheckResult checkRepository(@PathVariable UUID id, @PathVariable UUID repository) {
        return service.check(id, repository);
    }

    @GetMapping("/operations/{id}")
    Receipt operation(@PathVariable UUID id) {
        return service.receipt(id);
    }

    @PostMapping("/operations/{id}/resolve")
    Receipt resolve(@PathVariable UUID id) {
        return service.resolveReceipt(id);
    }

    record Create(String name, String url, String description, NexusService.Token token) {}
    record Edit(String expectedVersion, String name, String description, NexusService.Token token, JsonNode url) {}
    record Archive(String expectedVersion, Set<UUID> repositoryIds) {}
    record Register(String name, RepositoryType type) {}
}
