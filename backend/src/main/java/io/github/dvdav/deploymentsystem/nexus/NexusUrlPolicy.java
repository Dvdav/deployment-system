package io.github.dvdav.deploymentsystem.nexus;

import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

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
            URI input = URI.create(url.strip());
            String scheme = input.getScheme().toLowerCase(Locale.ROOT);
            String host = input.getHost().toLowerCase(Locale.ROOT);
            int port = input.getPort();
            boolean localHttp = scheme.equals("http") && allowLocalHttp && LOOPBACK.contains(host);
            if ((!scheme.equals("https") && !localHttp) || !allowedHosts.contains(host)
                    || input.getRawUserInfo() != null || input.getRawQuery() != null || input.getRawFragment() != null
                    || port == 0 || port > 65535) {
                throw new IllegalArgumentException();
            }
            String path = input.getRawPath();
            if (path.toLowerCase(Locale.ROOT).matches(".*%(?:2f|5c|25).*")
                    || Arrays.stream(input.getPath().split("/", -1)).anyMatch(segment -> segment.equals(".") || segment.equals("..")
                    || segment.chars().anyMatch(Character::isISOControl))) {
                throw new IllegalArgumentException();
            }
            if (port == (localHttp ? 80 : 443)) {
                port = -1;
            }
            return URI.create(scheme + "://" + host + (port == -1 ? "" : ":" + port) + path.replaceFirst("/+$", ""));
        } catch (IllegalArgumentException | NullPointerException ignored) {
            throw new IllegalArgumentException("Use an allowed HTTPS URL without credentials, query, or fragment.");
        }
    }

    URI endpoint(URI base, String resource) {
        return URI.create(normalize(base.toASCIIString()).toASCIIString() + "/service/rest/v1/" + resource);
    }
}
