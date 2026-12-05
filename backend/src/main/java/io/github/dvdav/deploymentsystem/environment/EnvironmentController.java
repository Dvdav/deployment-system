package io.github.dvdav.deploymentsystem.environment;

import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/environments")
class EnvironmentController {
    private final EnvironmentRepository repository;

    private final EnvironmentWrites writes;

    private final EnvironmentOperations operations;

    EnvironmentController(EnvironmentRepository repository, EnvironmentWrites writes, EnvironmentOperations operations) {
        this.repository = repository;
        this.writes = writes;
        this.operations = operations;
    }

    record Response(UUID id, String name, EnvironmentRepository.Group environmentGroup,
                    EnvironmentRepository.Status status, int sortOrder, String version) {
        static Response from(EnvironmentRepository.Environment row) {
            return new Response(row.id(), row.name(), row.environmentGroup(), row.status(),
                    row.sortOrder(), Long.toString(row.version()));
        }
    }

    record Create(String name) {}
    record Rename(String name, String expectedVersion) {}

    @PostMapping
    ResponseEntity<?> create(@RequestBody Create request) {
        return operations.write(() -> ResponseEntity.status(201).body(Response.from(writes.create(request.name()))));
    }

    @PatchMapping("/{id}")
    ResponseEntity<?> rename(@PathVariable UUID id, @RequestBody Rename request) {
        return operations.write(() -> ResponseEntity.ok(Response.from(writes.rename(id, request.name(), request.expectedVersion()))));
    }

    @PutMapping("/order")
    ResponseEntity<?> reorder(@RequestBody EnvironmentWrites.OrderRequest request) {
        return operations.write(() -> ResponseEntity.ok(writes.reorder(request).stream().map(Response::from).toList()));
    }

    record Restore(String expectedVersion) {}
    record AddHost(String name, String expectedVersion) {}

    @DeleteMapping("/{id}")
    ResponseEntity<?> archive(@PathVariable UUID id, @RequestParam(required = false) String expectedVersion) {
        return operations.write(() -> ResponseEntity.ok(Response.from(writes.changeStatus(id, expectedVersion, EnvironmentRepository.Status.ARCHIVED))));
    }

    @PostMapping("/{id}/restore")
    ResponseEntity<?> restore(@PathVariable UUID id, @RequestBody Restore request) {
        return operations.write(() -> ResponseEntity.ok(Response.from(writes.changeStatus(id, request.expectedVersion(), EnvironmentRepository.Status.ACTIVE))));
    }

    @GetMapping
    List<Response> list(@RequestParam(defaultValue = "false") boolean includeArchived) {
        return repository.listEnvironments(includeArchived).stream().map(Response::from).toList();
    }

    @GetMapping("/{id}")
    Response get(@PathVariable UUID id) {
        return repository.findEnvironment(id).map(Response::from).orElseThrow(EnvironmentMissing::new);
    }

    @GetMapping("/{id}/hosts")
    EnvironmentWrites.Hosts hosts(@PathVariable UUID id) {
        return writes.hosts(id);
    }

    @PostMapping("/{id}/hosts")
    ResponseEntity<?> addHost(@PathVariable UUID id, @RequestBody AddHost request) {
        return operations.write(() -> {
            var result = writes.addHost(id, request.name(), request.expectedVersion());
            return ResponseEntity.status(result.added() ? 201 : 200).body(result);
        });
    }

    @DeleteMapping("/{id}/hosts/{hostId}")
    ResponseEntity<?> unlink(@PathVariable UUID id, @PathVariable UUID hostId,
                                         @RequestParam(required = false) String expectedVersion) {
        return operations.write(() -> ResponseEntity.ok(java.util.Map.of("version", writes.unlink(id, hostId, expectedVersion))));
    }

    @PostMapping("/operations/{id}/resolve")
    EnvironmentOperations.Receipt resolve(@PathVariable UUID id) {
        return operations.resolve(id);
    }

    static class EnvironmentMissing extends RuntimeException {}
}
