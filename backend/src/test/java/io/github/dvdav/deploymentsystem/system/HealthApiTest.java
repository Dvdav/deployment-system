package io.github.dvdav.deploymentsystem.system;

import java.time.Duration;
import java.util.List;

import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

@Testcontainers
@SpringBootTest(webEnvironment = RANDOM_PORT)
class HealthApiTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.12");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TestRestTemplate http;

    @Test
    void reportsDatabaseOutageAndRecoversWithoutBackendRestart() throws JSONException {
        assertHealth("/api/health/ready", HttpStatus.OK, """
                {"status":"UP","database":"UP"}""");

        var docker = POSTGRES.getDockerClient();
        var containerId = POSTGRES.getContainerId();
        docker.pauseContainerCmd(containerId).exec();
        try {
            long started = System.nanoTime();
            assertHealth("/api/health/ready", HttpStatus.SERVICE_UNAVAILABLE, """
                    {"status":"DOWN","database":"DOWN"}""");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
            assertHealth("/api/health/live", HttpStatus.OK, """
                    {"status":"UP"}""");
        } finally {
            docker.unpauseContainerCmd(containerId).exec();
        }

        assertHealth("/api/health/ready", HttpStatus.OK, """
                {"status":"UP","database":"UP"}""");
    }

    @Test
    void unknownApiReturnsJsonEvenWhenBrowserRequestsHtml() {
        var headers = new HttpHeaders();
        headers.setAccept(List.of(MediaType.TEXT_HTML));
        var response = http.exchange("/api/health", HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
    }

    private void assertHealth(String path, HttpStatus status, String body) throws JSONException {
        var response = http.getForEntity(path, String.class);
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        JSONAssert.assertEquals(body, response.getBody(), true);
    }
}
