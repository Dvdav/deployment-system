package io.github.dvdav.deploymentsystem.jenkins;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobConnection;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobDefinition;
import io.github.dvdav.deploymentsystem.integration.CheckResult;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/jenkins-connections")
class JenkinsController {
    private static final String OPERATION = "X-Operation-Id";
    private final JenkinsService service;

    JenkinsController(JenkinsService service) {
        this.service = service;
    }

    @GetMapping
    List<ExternalJobConnection> list(@RequestParam(defaultValue = "false") boolean includeArchived) {
        return service.connections(includeArchived);
    }

    @GetMapping("/{id}")
    ExternalJobConnection get(@PathVariable UUID id) {
        return service.connection(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ExternalJobConnection create(@RequestHeader(name = OPERATION, required = false) UUID operation, @RequestBody Create body) {
        return service.create(operation, body.name(), body.url(), body.description(), body.token(), body.jobPaths());
    }

    @PatchMapping("/{id}")
    ExternalJobConnection edit(@PathVariable UUID id, @RequestHeader(name = OPERATION, required = false) UUID operation,
                               @RequestBody Edit body) {
        if (body.url() != null) {
            throw JenkinsProblem.invalid("The URL of a saved Jenkins connection cannot be changed.");
        }
        return service.edit(operation, id, version(body.expectedVersion()), body.name(), body.description(), body.token());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archive(@PathVariable UUID id, @RequestHeader(name = OPERATION, required = false) UUID operation, @RequestBody Archive body) {
        service.archiveConnection(operation, id, version(body.expectedVersion()), body.jobIds());
    }

    @GetMapping("/{id}/jobs")
    List<JenkinsService.JobView> jobs(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean includeArchived) {
        return service.jobs(id, includeArchived);
    }

    @PostMapping("/{id}/jobs")
    @ResponseStatus(HttpStatus.CREATED)
    ExternalJobDefinition register(@PathVariable UUID id, @RequestHeader(name = OPERATION, required = false) UUID operation,
                                   @RequestBody JobRequest body) {
        return service.addJob(operation, id, body.fullPath(), body.confirmation());
    }

    @DeleteMapping("/{id}/jobs/{job}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archiveJob(@PathVariable UUID id, @PathVariable UUID job, @RequestHeader(name = OPERATION, required = false) UUID operation,
                    @RequestBody ArchiveJob body) {
        service.archiveJob(operation, id, job, version(body.expectedVersion()));
    }

    @PostMapping("/{id}/jobs/{job}/confirm-type")
    ExternalJobDefinition confirmType(@PathVariable UUID id, @PathVariable UUID job,
                                      @RequestHeader(name = OPERATION, required = false) UUID operation,
                                      @RequestBody JenkinsService.Confirmation confirmation) {
        return service.changeType(operation, id, job, confirmation);
    }

    @PostMapping("/{id}/check")
    CheckResult check(@PathVariable UUID id) {
        return service.check(id, null);
    }

    @PostMapping("/{id}/jobs/{job}/check")
    CheckResult checkJob(@PathVariable UUID id, @PathVariable UUID job) {
        return service.check(id, job);
    }

    @PostMapping("/{id}/jobs/{job}/sync")
    JenkinsService.SyncResult sync(@PathVariable UUID id, @PathVariable UUID job) {
        return service.sync(id, job);
    }

    @PostMapping("/operations/{id}/resolve")
    JenkinsWrites.Receipt resolve(@PathVariable UUID id) {
        return service.resolve(id);
    }

    private static long version(Long value) {
        if (value == null || value < 0) {
            throw JenkinsProblem.invalid("Provide the current configuration version.");
        }
        return value;
    }

    record Create(String name, String url, String description, JenkinsService.Token token, List<String> jobPaths) {}
    record Edit(Long expectedVersion, String name, String description, JenkinsService.Token token, JsonNode url) {}
    record Archive(Long expectedVersion, Set<UUID> jobIds) {}
    record ArchiveJob(Long expectedVersion) {}
    record JobRequest(String fullPath, JenkinsService.Confirmation confirmation) {}
}
