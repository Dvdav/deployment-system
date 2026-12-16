package io.github.dvdav.deploymentsystem.nexus;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.time.Duration;

import io.github.dvdav.deploymentsystem.integration.ReadOnlyHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class NexusHttpClient {
    private final NexusUrlPolicy urls;
    private final ReadOnlyHttpClient transport;

    NexusHttpClient(NexusUrlPolicy urls,
                    @Value("${ds.nexus.connect-timeout:5s}") Duration connectTimeout,
                    @Value("${ds.nexus.response-timeout:10s}") Duration responseTimeout,
                    @Value("${ds.nexus.total-timeout:30s}") Duration totalTimeout,
                    @Value("${ds.nexus.attempts:3}") int attempts,
                    @Value("${ds.nexus.retry-delays:1s,2s}") Duration[] delays) {
        this.urls = urls;
        this.transport = new ReadOnlyHttpClient(connectTimeout, responseTimeout, totalTimeout, attempts, delays);
    }

    long deadline() {
        return transport.deadline();
    }

    HttpResponse<byte[]> get(URI base, String resource, String authorization, long deadline)
            throws IOException, InterruptedException {
        return transport.get(urls.endpoint(base, resource), authorization, deadline);
    }
}
