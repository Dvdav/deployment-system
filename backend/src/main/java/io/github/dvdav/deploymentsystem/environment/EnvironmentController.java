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
    private final EnvironmentService service;

    private final EnvironmentOperations operations;

    EnvironmentController(EnvironmentService service, EnvironmentOperations operations) {
        this.service = service;
        this.operations = operations;
    }

    @PostMapping
    ResponseEntity<Response> create(@RequestBody Create request) {
        return operations.write(() -> ResponseEntity.status(201).body(Response.from(service.create(request.name()))));
    }

    @PatchMapping("/{id}")
    ResponseEntity<Response> rename(@PathVariable UUID id, @RequestBody Rename request) {
        return operations.write(() -> ResponseEntity.ok(Response.from(service.rename(id, request.name(), request.expectedVersion()))));
    }

    @PutMapping("/order")
    ResponseEntity<List<Response>> reorder(@RequestBody EnvironmentService.OrderRequest request) {
        return operations.write(() -> ResponseEntity.ok(service.reorder(request).stream().map(Response::from).toList()));
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Response> archive(@PathVariable UUID id, @RequestParam(required = false) String expectedVersion) {
        return operations.write(() -> ResponseEntity.ok(Response.from(service.changeStatus(id, expectedVersion, Environment.Status.ARCHIVED))));
    }

    @PostMapping("/{id}/restore")
    ResponseEntity<Response> restore(@PathVariable UUID id, @RequestBody Restore request) {
        return operations.write(() -> ResponseEntity.ok(Response.from(service.changeStatus(id, request.expectedVersion(), Environment.Status.ACTIVE))));
    }

    @GetMapping
    List<Response> list(@RequestParam(defaultValue = "false") boolean includeArchived) {
        return service.listEnvironments(includeArchived).stream().map(Response::from).toList();
    }

    @GetMapping("/{id}")
    Response get(@PathVariable UUID id) {
        return Response.from(service.getEnvironment(id));
    }

    @GetMapping("/{id}/hosts")
    HostsResponse hosts(@PathVariable UUID id) {
        var result = service.hosts(id);
        return new HostsResponse(result.hosts().stream().map(HostResponse::from).toList(), result.version());
    }

    @PostMapping("/{id}/hosts")
    ResponseEntity<HostChangeResponse> addHost(@PathVariable UUID id, @RequestBody AddHost request) {
        return operations.write(() -> {
            var result = service.addHost(id, request.name(), request.expectedVersion());
            return ResponseEntity.status(result.added() ? 201 : 200).body(
                    new HostChangeResponse(HostResponse.from(result.host()), result.version(), result.added()));
        });
    }

    @DeleteMapping("/{id}/hosts/{hostId}")
    ResponseEntity<VersionResponse> unlink(@PathVariable UUID id, @PathVariable UUID hostId,
                                         @RequestParam(required = false) String expectedVersion) {
        return operations.write(() -> ResponseEntity.ok(new VersionResponse(service.unlink(id, hostId, expectedVersion))));
    }

    @PostMapping("/operations/{id}/resolve")
    ReceiptResponse resolve(@PathVariable UUID id) {
        var receipt = operations.resolve(id);
        return new ReceiptResponse(receipt.status(), receipt.response());
    }

    record Response(UUID id, String name, String environmentGroup,
                    String status, int sortOrder, String version) {
        static Response from(Environment row) {
            return new Response(row.id(), row.name(), row.environmentGroup().name(), row.status().name(),
                    row.sortOrder(), Long.toString(row.version()));
        }
    }

    record HostResponse(UUID id, String name) {
        static HostResponse from(Environment.Host host) {
            return new HostResponse(host.id(), host.name());
        }
    }

    record HostsResponse(List<HostResponse> hosts, String version) {}

    record HostChangeResponse(HostResponse host, String version, boolean added) {}

    record VersionResponse(String version) {}

    record ReceiptResponse(int status, String response) {}

    record Create(String name) {}

    record Rename(String name, Long expectedVersion) {}

    record Restore(String expectedVersion) {}

    record AddHost(String name, Long expectedVersion) {}
}
