package io.github.dvdav.deploymentsystem.jenkins;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobContractRevision.Contract;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobContractRevision.Parameter;
import io.github.dvdav.deploymentsystem.externaljob.ExternalJobDefinition.JobType;
import io.github.dvdav.deploymentsystem.integration.CheckResult;
import io.github.dvdav.deploymentsystem.integration.IntegrationCheck;
import io.github.dvdav.deploymentsystem.integration.IntegrationUrl;
import io.github.dvdav.deploymentsystem.integration.ReadOnlyHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static io.github.dvdav.deploymentsystem.integration.CheckResult.Status.*;

@Component
class JenkinsClient implements IntegrationCheck<JenkinsClient.Credentials, String> {
    private static final String WHO = "/whoAmI/api/json?tree=name,authenticated,anonymous";
    private static final String JOB = "/api/json?tree=_class,name,fullName";
    private static final String PARAMETERS = "/api/json?tree=_class,name,fullName,property[_class,parameterDefinitions[_class,type,name,description,required,choices,defaultParameterValue[value]]],actions[_class,parameterDefinitions[_class,type,name,description,required,choices,defaultParameterValue[value]]]";
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");
    private static final Set<String> SIMPLE_TYPES = Set.of("StringParameterDefinition", "TextParameterDefinition",
            "BooleanParameterDefinition", "ChoiceParameterDefinition", "RunParameterDefinition");
    private final ReadOnlyHttpClient http;
    private final ObjectMapper json;
    private final Set<String> allowedHosts;
    private final boolean allowLocalHttp;

    JenkinsClient(ObjectMapper json, @Value("${ds.security.jenkins.allowed-hosts:}") String allowedHosts,
                  @Value("${ds.security.jenkins.allow-local-http:false}") boolean localHttp,
                  @Value("${ds.jenkins.connect-timeout:5s}") Duration connect,
                  @Value("${ds.jenkins.response-timeout:10s}") Duration response,
                  @Value("${ds.jenkins.total-timeout:30s}") Duration total,
                  @Value("${ds.jenkins.attempts:3}") int attempts,
                  @Value("${ds.jenkins.retry-delays:1s,2s}") Duration[] delays) {
        this.json = json;
        this.allowedHosts = Arrays.stream(allowedHosts.split(",")).map(String::strip).filter(host -> !host.isEmpty())
                .map(host -> host.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        this.allowLocalHttp = localHttp;
        this.http = new ReadOnlyHttpClient(connect, response, total, attempts, delays);
    }

    URI checkedUrl(String input) {
        URI url = IntegrationUrl.normalize(input);
        if (!allowedHosts.contains(url.getHost()) || (url.getScheme().equals("http")
                && (!allowLocalHttp || !LOOPBACK.contains(url.getHost())))) {
            throw new IllegalArgumentException("The Jenkins URL is blocked by the application's URL policy.");
        }
        return url;
    }

    Inspection open(Credentials credentials) {
        return new Inspection(credentials, http.deadline());
    }

    @Override public CheckResult checkConnection(Credentials credentials) {
        try {
            open(credentials).verifyController();
            return success();
        } catch (RemoteFailure failure) {
            return failure.result();
        }
    }

    @Override public CheckResult checkResource(Credentials credentials, String resource) {
        try {
            Inspection inspection = open(credentials);
            inspection.verify();
            inspection.job(resource, false);
            return success();
        } catch (RemoteFailure failure) {
            return failure.result();
        }
    }

    final class Inspection {
        private final Credentials credentials;
        private final long deadline;

        Inspection(Credentials credentials, long deadline) {
            this.credentials = credentials;
            this.deadline = deadline;
        }

        void verify() {
            try {
                JsonNode unauthenticated = get(WHO, false, false);
                if (!unauthenticated.path("anonymous").isBoolean() || !unauthenticated.path("anonymous").booleanValue()) {
                    throw failure("JENKINS_AUTH_NOT_PROVEN");
                }
            } catch (RemoteFailure failure) {
                if (!Set.of("JENKINS_AUTHENTICATION_FAILED", "JENKINS_ACCESS_DENIED").contains(failure.result().errorCode())) {
                    throw failure;
                }
            }
            JsonNode identity = get(WHO, false);
            if (!identity.path("authenticated").isBoolean() || !identity.path("anonymous").isBoolean()
                    || !identity.path("name").isTextual()) {
                throw failure("JENKINS_API_ERROR");
            }
            if (!identity.path("authenticated").booleanValue() || identity.path("anonymous").booleanValue()
                    || !credentials.username().equals(identity.path("name").textValue())) {
                throw failure("JENKINS_AUTHENTICATION_FAILED");
            }
        }

        void verifyController() {
            verify();
            String type = get("/api/json?tree=_class", false).path("_class").asText();
            if (!Set.of("hudson.model.Hudson", "jenkins.model.Jenkins").contains(type)) {
                throw failure("JENKINS_API_ERROR");
            }
        }

        Metadata job(String fullPath, boolean readParameters) {
            String path = jobPath(fullPath);
            JsonNode metadata = get(path + (readParameters ? PARAMETERS : JOB), true);
            return parse(metadata, fullPath, readParameters);
        }

        Metadata branch(String parent, String branch) {
            // Jenkins Branch API stores branch names containing slashes as encoded item names.
            String item = branch.replace("%", "%25").replace("/", "%2F")
                    .replace("?", "%3F").replace("#", "%23").replace("[", "%5B")
                    .replace("]", "%5D").replace("\\", "%5C");
            var metadata = parse(get(jobPath(parent) + "/job/" + encode(item) + PARAMETERS, true), parent + "/" + item, true);
            if (metadata.type() != JobType.PIPELINE) {
                throw failure("JENKINS_UNSUPPORTED_JOB");
            }
            return metadata;
        }

        private JsonNode get(String path, boolean job) {
            return get(path, job, true);
        }

        private JsonNode get(String path, boolean job, boolean authenticate) {
            try {
                URI base = checkedUrl(credentials.url().toASCIIString());
                URI endpoint = URI.create(base.toASCIIString() + path.replace("[", "%5B").replace("]", "%5D"));
                var reply = http.get(endpoint, authenticate ? credentials.header() : null, deadline);
                if (reply.statusCode() != 200) {
                    throw failure(switch (reply.statusCode()) {
                        case 401 -> "JENKINS_AUTHENTICATION_FAILED";
                        case 403 -> "JENKINS_ACCESS_DENIED";
                        case 404 -> job ? "JENKINS_JOB_NOT_FOUND" : "JENKINS_API_ERROR";
                        case 429 -> "JENKINS_THROTTLED";
                        case 502, 503, 504 -> "JENKINS_UNAVAILABLE";
                        default -> "JENKINS_API_ERROR";
                    });
                }
                JsonNode document = json.readTree(reply.body());
                if (document == null || !document.isObject()) {
                    throw failure("JENKINS_API_ERROR");
                }
                return document;
            } catch (IllegalArgumentException ignored) {
                throw failure("JENKINS_URL_NOT_ALLOWED");
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                throw failure("JENKINS_NETWORK_ERROR");
            } catch (JacksonException | ReadOnlyHttpClient.InvalidResponse ignored) {
                throw failure("JENKINS_API_ERROR");
            } catch (IOException error) {
                if (ReadOnlyHttpClient.hasTlsFailure(error)) {
                    throw failure("JENKINS_TLS_ERROR");
                }
                throw failure(error instanceof HttpTimeoutException ? "JENKINS_TIMEOUT" : "JENKINS_NETWORK_ERROR");
            }
        }
    }

    static String fullPath(String value) {
        if (value == null || value.length() > 1024 || value.getBytes(StandardCharsets.UTF_8).length > 2048) {
            throw JenkinsProblem.invalid("Enter a valid Jenkins job full path.");
        }
        String trimmed = value.strip();
        if (Arrays.stream(trimmed.split("/", -1)).anyMatch(segment -> segment.isBlank() || segment.equals(".")
                || segment.equals("..") || segment.chars().anyMatch(Character::isISOControl))) {
            throw JenkinsProblem.invalid("Use slash-separated folder and job names, such as Team/Deploy.");
        }
        return trimmed;
    }

    private static String jobPath(String fullPath) {
        return Arrays.stream(fullPath(fullPath).split("/", -1)).map(segment -> "/job/" + encode(segment)).collect(Collectors.joining());
    }

    private static String encode(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static Metadata parse(JsonNode metadata, String expectedPath, boolean readParameters) {
        if (!expectedPath.equals(metadata.path("fullName").textValue()) || !metadata.path("name").isTextual()
                || metadata.path("name").textValue().isBlank()) {
            throw failure("JENKINS_API_ERROR");
        }
        JobType type = switch (metadata.path("_class").asText()) {
            case "org.jenkinsci.plugins.workflow.job.WorkflowJob" -> JobType.PIPELINE;
            case "org.jenkinsci.plugins.workflow.multibranch.WorkflowMultiBranchProject" -> JobType.MULTIBRANCH;
            default -> throw failure("JENKINS_UNSUPPORTED_JOB");
        };
        Contract contract = readParameters && type == JobType.PIPELINE ? contract(metadata) : null;
        return new Metadata(metadata.path("name").textValue(), type, contract);
    }

    private static Contract contract(JsonNode job) {
        try {
            JsonNode properties = job.path("property");
            if (!properties.isArray()) {
                throw failure("JENKINS_CONTRACT_UNAVAILABLE");
            }
            for (JsonNode group : properties) {
                if (group.has("parameterDefinitions") || group.path("_class").asText().endsWith("ParametersDefinitionProperty")) {
                    return parseParameters(group.path("parameterDefinitions"));
                }
            }
            JsonNode actions = job.path("actions");
            if (actions.isArray()) {
                for (JsonNode group : actions) {
                    if (group.has("parameterDefinitions")) {
                        return parseParameters(group.path("parameterDefinitions"));
                    }
                }
            }
            return new Contract(List.of());
        } catch (IllegalArgumentException ignored) {
            throw failure("JENKINS_CONTRACT_UNAVAILABLE");
        }
    }

    private static Contract parseParameters(JsonNode definitions) {
        if (!definitions.isArray()) {
            throw failure("JENKINS_CONTRACT_UNAVAILABLE");
        }
        var result = new ArrayList<Parameter>();
        for (JsonNode parameter : definitions) {
            String type = parameter.path("type").textValue();
            if (type == null) {
                String className = parameter.path("_class").asText();
                type = className.substring(className.lastIndexOf('.') + 1);
            }
            String name = parameter.path("name").textValue();
            boolean sensitive = !SIMPLE_TYPES.contains(type) || (name != null
                    && name.toLowerCase(Locale.ROOT).matches(".*(password|passphrase|secret|credential|token|private.?key).*"));
            var choices = new ArrayList<String>();
            JsonNode options = parameter.path("choices");
            if (!sensitive && options.isArray()) {
                for (JsonNode option : options) {
                    if (!option.isTextual()) {
                        throw failure("JENKINS_CONTRACT_UNAVAILABLE");
                    }
                    choices.add(option.textValue());
                }
            }
            JsonNode defaultValue = parameter.path("defaultParameterValue").get("value");
            if (defaultValue != null && !defaultValue.isValueNode()) {
                defaultValue = null;
            }
            result.add(new Parameter(name, type,
                    parameter.path("required").isBoolean() ? parameter.path("required").booleanValue() : null,
                    defaultValue, options.isArray() ? choices : null, parameter.path("description").textValue(), sensitive));
        }
        return new Contract(result);
    }

    static CheckResult success() {
        return new CheckResult(SUCCESS, null, "Jenkins check succeeded.", Instant.now());
    }

    static RemoteFailure failure(String code) {
        return new RemoteFailure(new CheckResult(Set.of("JENKINS_TIMEOUT", "JENKINS_NETWORK_ERROR", "JENKINS_UNAVAILABLE").contains(code)
                ? UNREACHABLE : DEGRADED, code, message(code), Instant.now()));
    }

    static String message(String code) {
        if (code == null) {
            return "Jenkins check succeeded.";
        }
        return switch (code) {
            case "JENKINS_AUTHENTICATION_FAILED" -> "Jenkins could not authenticate the supplied account.";
            case "JENKINS_AUTH_NOT_PROVEN" -> "Jenkins reports a signed-in account without an API token.";
            case "JENKINS_ACCESS_DENIED" -> "The Jenkins account lacks read access.";
            case "JENKINS_JOB_NOT_FOUND" -> "The Jenkins job or branch does not exist or is invisible to this account.";
            case "JENKINS_UNSUPPORTED_JOB" -> "Jenkins returned a job type outside Pipeline and Multibranch Pipeline.";
            case "JENKINS_CONTRACT_UNAVAILABLE" -> "Jenkins did not return usable parameter definitions.";
            case "JENKINS_TIMEOUT" -> "The Jenkins request timed out.";
            case "JENKINS_NETWORK_ERROR" -> "A network error interrupted the Jenkins request.";
            case "JENKINS_UNAVAILABLE" -> "Jenkins is temporarily unavailable.";
            case "JENKINS_THROTTLED" -> "Jenkins is rate limiting requests.";
            case "JENKINS_TLS_ERROR" -> "Jenkins TLS validation failed.";
            case "JENKINS_URL_NOT_ALLOWED" -> "The Jenkins URL is blocked by the application's URL policy.";
            case "CREDENTIALS_UNAVAILABLE" -> "The stored Jenkins API token could not be decrypted.";
            default -> "Jenkins returned an unexpected API response.";
        };
    }

    record Metadata(String name, JobType type, Contract contract) {}

    record Credentials(URI url, String username, String header) {
        static Credentials from(URI url, byte[] raw) {
            String pair = new String(raw, StandardCharsets.UTF_8);
            int separator = pair.indexOf(':');
            if (separator <= 0) {
                throw failure("CREDENTIALS_UNAVAILABLE");
            }
            return new Credentials(url, pair.substring(0, separator), "Basic " + Base64.getEncoder().encodeToString(raw));
        }

        @Override public String toString() {
            return "Jenkins credentials [redacted]";
        }
    }

    static final class RemoteFailure extends RuntimeException {
        private final CheckResult result;

        private RemoteFailure(CheckResult result) {
            super(result.message());
            this.result = result;
        }

        CheckResult result() {
            return result;
        }
    }
}
