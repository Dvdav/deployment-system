package io.github.dvdav.deploymentsystem.integration;

import java.net.URI;
import java.util.Arrays;
import java.util.Locale;

public final class IntegrationUrl {
    private IntegrationUrl() {}

    public static URI normalize(String url) {
        try {
            URI input = URI.create(url.strip());
            String scheme = input.getScheme().toLowerCase(Locale.ROOT);
            String host = input.getHost().toLowerCase(Locale.ROOT);
            int port = input.getPort();
            if ((!scheme.equals("https") && !scheme.equals("http")) || input.getRawUserInfo() != null
                    || input.getRawQuery() != null || input.getRawFragment() != null || port == 0 || port > 65535) {
                throw new IllegalArgumentException();
            }
            String path = input.getRawPath();
            if (path.toLowerCase(Locale.ROOT).matches(".*%(?:2f|5c|25).*")
                    || Arrays.stream(input.getPath().split("/", -1)).anyMatch(segment -> segment.equals(".")
                    || segment.equals("..") || segment.chars().anyMatch(Character::isISOControl))) {
                throw new IllegalArgumentException();
            }
            if (port == (scheme.equals("https") ? 443 : 80)) {
                port = -1;
            }
            return URI.create(scheme + "://" + host + (port == -1 ? "" : ":" + port) + path.replaceFirst("/+$", ""));
        } catch (IllegalArgumentException | NullPointerException ignored) {
            throw new IllegalArgumentException("Invalid integration URL.");
        }
    }
}
