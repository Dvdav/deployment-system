package io.github.dvdav.deploymentsystem.nexus;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dvdav.deploymentsystem.integration.CheckResult;
import io.github.dvdav.deploymentsystem.integration.IntegrationCheck;
import io.github.dvdav.deploymentsystem.integration.ReadOnlyHttpClient;
import org.springframework.stereotype.Service;

import static io.github.dvdav.deploymentsystem.integration.CheckResult.Status.*;

@Service
class NexusCheckService implements IntegrationCheck<NexusCheckService.Connection, String> {
    private final NexusHttpClient http;
    private final ObjectMapper json;

    NexusCheckService(NexusHttpClient http, ObjectMapper json) {
        this.http = http;
        this.json = json;
    }

    @Override public CheckResult checkConnection(Connection connection) {
        return check(connection, null);
    }

    @Override public CheckResult checkResource(Connection connection, String repository) {
        return check(connection, repository);
    }

    private CheckResult check(Connection connection, String repository) {
        try {
            long deadline = http.deadline();
            int anonymous = http.get(connection.url(), "repositories", null, deadline).statusCode();
            if (anonymous == 200) {
                return degraded("NEXUS_AUTH_NOT_PROVEN");
            }
            if (anonymous != 401 && anonymous != 403) {
                return fromHttp(anonymous);
            }

            var response = http.get(connection.url(), "repositories", connection.authorization(), deadline);
            if (response.statusCode() != 200) {
                return fromHttp(response.statusCode());
            }
            JsonNode repositories = json.readTree(response.body());
            if (repositories == null || !repositories.isArray()
                    || java.util.stream.StreamSupport.stream(repositories.spliterator(), false)
                    .anyMatch(item -> !item.path("name").isTextual())) {
                return degraded("NEXUS_API_ERROR");
            }
            if (repository == null) {
                return result(SUCCESS, null);
            }

            for (JsonNode candidate : repositories) {
                if (repository.equals(candidate.path("name").textValue())) {
                    var assets = http.get(connection.url(),
                            "assets?repository=" + URLEncoder.encode(repository, StandardCharsets.UTF_8),
                            connection.authorization(), deadline);
                    if (assets.statusCode() != 200) {
                        return fromHttp(assets.statusCode());
                    }
                    JsonNode page = json.readTree(assets.body());
                    if (page == null || !page.path("items").isArray()) {
                        return degraded("NEXUS_API_ERROR");
                    }
                    return result(SUCCESS, null);
                }
            }
            return degraded("NEXUS_REPOSITORY_NOT_VISIBLE");
        } catch (IllegalArgumentException ignored) {
            return degraded("NEXUS_URL_NOT_ALLOWED");
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
            return result(UNREACHABLE, "NEXUS_NETWORK_ERROR");
        } catch (JacksonException | ReadOnlyHttpClient.InvalidResponse ignored) {
            return degraded("NEXUS_API_ERROR");
        } catch (IOException failure) {
            if (ReadOnlyHttpClient.hasTlsFailure(failure)) {
                return degraded("NEXUS_TLS_ERROR");
            }
            return result(UNREACHABLE, failure instanceof HttpTimeoutException ? "NEXUS_TIMEOUT" : "NEXUS_NETWORK_ERROR");
        }
    }

    private CheckResult fromHttp(int status) {
        return switch (status) {
            case 401 -> degraded("NEXUS_AUTHENTICATION_FAILED");
            case 403 -> degraded("NEXUS_ACCESS_DENIED");
            case 404 -> degraded("NEXUS_NOT_FOUND");
            case 429 -> degraded("NEXUS_THROTTLED");
            case 502, 503, 504 -> result(UNREACHABLE, "NEXUS_UNAVAILABLE");
            default -> degraded("NEXUS_API_ERROR");
        };
    }

    static CheckResult degraded(String code) {
        return result(DEGRADED, code);
    }

    private static CheckResult result(CheckResult.Status status, String code) {
        return new CheckResult(status, code, message(code), Instant.now());
    }

    static String message(String code) {
        if (code == null) {
            return "Nexus check succeeded.";
        }
        return switch (code) {
            case "NEXUS_AUTH_NOT_PROVEN" -> "The Nexus API accepts anonymous requests. Authentication could not be verified.";
            case "NEXUS_AUTHENTICATION_FAILED" -> "Nexus rejected the User Token.";
            case "NEXUS_ACCESS_DENIED" -> "The User Token lacks read access to the Nexus API.";
            case "NEXUS_NOT_FOUND" -> "The Nexus API or repository was not found.";
            case "NEXUS_REPOSITORY_NOT_VISIBLE" -> "The repository does not exist or is invisible to the User Token.";
            case "NEXUS_THROTTLED" -> "Nexus is rate limiting requests.";
            case "NEXUS_UNAVAILABLE" -> "Nexus is temporarily unavailable.";
            case "NEXUS_TIMEOUT" -> "The Nexus check timed out.";
            case "NEXUS_NETWORK_ERROR" -> "A network error interrupted the Nexus check.";
            case "NEXUS_TLS_ERROR" -> "Nexus TLS validation failed.";
            case "NEXUS_URL_NOT_ALLOWED" -> "The Nexus URL is blocked by the application's URL policy.";
            case "CREDENTIALS_UNAVAILABLE" -> "The stored User Token cannot be decrypted.";
            default -> "Nexus returned an unexpected API response.";
        };
    }

    record Connection(URI url, String authorization) {
        @Override public String toString() {
            return "Nexus connection credentials [redacted]";
        }
    }
}
