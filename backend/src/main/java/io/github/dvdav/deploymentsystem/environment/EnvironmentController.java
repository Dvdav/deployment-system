package io.github.dvdav.deploymentsystem.environment;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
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

    EnvironmentController(EnvironmentRepository repository, EnvironmentWrites writes) {
        this.repository = repository;
        this.writes = writes;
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
    @ResponseStatus(HttpStatus.CREATED)
    Response create(@RequestBody Create request) {
        return Response.from(writes.create(request.name()));
    }

    @PatchMapping("/{id}")
    Response rename(@PathVariable UUID id, @RequestBody Rename request) {
        return Response.from(writes.rename(id, request.name(), request.expectedVersion()));
    }

    @org.springframework.web.bind.annotation.PutMapping("/order")
    List<Response> reorder(@RequestBody EnvironmentWrites.OrderRequest request) {
        return writes.reorder(request).stream().map(Response::from).toList();
    }

    record Restore(String expectedVersion) {}

    @org.springframework.web.bind.annotation.DeleteMapping("/{id}")
    Response archive(@PathVariable UUID id, @RequestParam(required = false) String expectedVersion) {
        return Response.from(writes.changeStatus(id, expectedVersion, EnvironmentRepository.Status.ARCHIVED));
    }

    @PostMapping("/{id}/restore")
    Response restore(@PathVariable UUID id, @RequestBody Restore request) {
        return Response.from(writes.changeStatus(id, request.expectedVersion(), EnvironmentRepository.Status.ACTIVE));
    }

    @GetMapping
    List<Response> list(@RequestParam(defaultValue = "false") boolean includeArchived) {
        return repository.listEnvironments(includeArchived).stream().map(Response::from).toList();
    }

    @GetMapping("/{id}")
    Response get(@PathVariable UUID id) {
        return repository.findEnvironment(id).map(Response::from).orElseThrow(EnvironmentMissing::new);
    }

    static class EnvironmentMissing extends RuntimeException {}
}
