package io.github.dvdav.deploymentsystem.nexus;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class NexusUrlPolicyTest {
    @Test
    void normalizesOriginAndPreservesContextPath() {
        var policy = new NexusUrlPolicy(" nexus.example.org, localhost ", true);
        assertThat(policy.normalize("HTTPS://NEXUS.EXAMPLE.ORG:443/Nexus/").toString())
                .isEqualTo("https://nexus.example.org/Nexus");
        assertThat(policy.normalize("http://LOCALHOST:80/Nexus/").toString()).isEqualTo("http://localhost/Nexus");
        assertThat(policy.endpoint(policy.normalize("https://nexus.example.org:8443"),
                "assets?repository=a%2Bb").toString())
                .isEqualTo("https://nexus.example.org:8443/service/rest/v1/assets?repository=a%2Bb");
    }

    @Test
    void requiresAnExactAllowedHostAndRefusesAmbiguousUrls() {
        var policy = new NexusUrlPolicy("nexus.example.org,127.0.0.1", false);
        for (String url : java.util.List.of("http://127.0.0.1", "http://nexus.example.org",
                "https://nexus.example.org.other.example", "https://name@nexus.example.org",
                "https://nexus.example.org:0", "https://nexus.example.org:65536",
                "https://nexus.example.org/?", "https://nexus.example.org/#", "https://nexus.example.org/%2e%2e",
                "https://nexus.example.org/%2f", "https://nexus.example.org/%252e%252e")) {
            assertThatThrownBy(() -> policy.normalize(url)).as(url).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new NexusUrlPolicy("nexus.example.org", true).normalize("http://nexus.example.org"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
