package io.github.dvdav.deploymentsystem.nexus;

import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import io.github.dvdav.deploymentsystem.integration.IntegrationUrl;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class NexusUrlPolicy {
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");
    private final Set<String> allowedHosts;
    private final boolean allowLocalHttp;

    NexusUrlPolicy(@Value("${ds.security.nexus.allowed-hosts:}") String allowedHosts,
                   @Value("${ds.security.nexus.allow-local-http:false}") boolean allowLocalHttp) {
        this.allowedHosts = Arrays.stream(allowedHosts.split(",")).map(String::strip)
                .map(host -> host.toLowerCase(Locale.ROOT)).filter(host -> !host.isEmpty()).collect(Collectors.toSet());
        this.allowLocalHttp = allowLocalHttp;
    }

    URI normalize(String url) {
        try {
            URI normalized = IntegrationUrl.normalize(url);
            String host = normalized.getHost();
            boolean localHttp = allowLocalHttp && LOOPBACK.contains(host);
            if ((!normalized.getScheme().equals("https") && !localHttp) || !allowedHosts.contains(host)) {
                throw new IllegalArgumentException();
            }
            return normalized;
        } catch (IllegalArgumentException ignored) {
            throw new IllegalArgumentException("Use an allowed HTTPS URL without credentials, query, or fragment.");
        }
    }

    URI endpoint(URI base, String resource) {
        return URI.create(normalize(base.toASCIIString()).toASCIIString() + "/service/rest/v1/" + resource);
    }
}
