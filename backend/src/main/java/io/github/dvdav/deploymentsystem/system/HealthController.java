package io.github.dvdav.deploymentsystem.system;

import java.time.Duration;
import java.util.Map;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.WebAsyncTask;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class HealthController {

    private final JdbcTemplate jdbc;
    private final AsyncTaskExecutor executor;
    private final long timeoutMillis;

    HealthController(JdbcTemplate jdbc, @Qualifier("readinessExecutor") AsyncTaskExecutor executor,
                     @Value("${deployment.health.readiness-timeout}") Duration timeout) {
        this.jdbc = jdbc;
        this.executor = executor;
        this.timeoutMillis = timeout.toMillis();
        if (timeoutMillis < 1) {
            throw new IllegalArgumentException("Readiness timeout must be at least one millisecond");
        }
    }

    @GetMapping("/api/health/live")
    ResponseEntity<Map<String, String>> live() {
        return response(HttpStatus.OK, Map.of("status", "UP"));
    }

    @GetMapping("/api/health/ready")
    WebAsyncTask<ResponseEntity<Map<String, String>>> ready() {
        var task = new WebAsyncTask<>(timeoutMillis, executor, this::checkDatabase);
        task.onTimeout(this::unavailable);
        return task;
    }

    private ResponseEntity<Map<String, String>> checkDatabase() {
        try {
            jdbc.queryForObject("SELECT 1", Integer.class);
            return response(HttpStatus.OK, Map.of("status", "UP", "database", "UP"));
        } catch (DataAccessException failure) {
            return unavailable();
        }
    }

    @ExceptionHandler(TaskRejectedException.class)
    ResponseEntity<Map<String, String>> unavailable() {
        return response(HttpStatus.SERVICE_UNAVAILABLE, Map.of("status", "DOWN", "database", "DOWN"));
    }

    private static ResponseEntity<Map<String, String>> response(HttpStatus status, Map<String, String> body) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore())
                .body(body);
    }
}
