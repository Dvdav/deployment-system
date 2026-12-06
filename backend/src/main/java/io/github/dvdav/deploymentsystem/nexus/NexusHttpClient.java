package io.github.dvdav.deploymentsystem.nexus;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class NexusHttpClient {
    private static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;
    private final NexusUrlPolicy urls;
    private final HttpClient client;
    private final Duration responseTimeout;
    private final Duration totalTimeout;
    private final int attempts;
    private final List<Duration> delays;

    NexusHttpClient(NexusUrlPolicy urls,
                    @Value("${ds.nexus.connect-timeout:5s}") Duration connectTimeout,
                    @Value("${ds.nexus.response-timeout:10s}") Duration responseTimeout,
                    @Value("${ds.nexus.total-timeout:30s}") Duration totalTimeout,
                    @Value("${ds.nexus.attempts:3}") int attempts,
                    @Value("${ds.nexus.retry-delays:1s,2s}") Duration[] delays) {
        if (attempts < 1 || responseTimeout.isNegative() || responseTimeout.isZero()
                || totalTimeout.isNegative() || totalTimeout.isZero()
                || delays.length == 0 || List.of(delays).stream().anyMatch(Duration::isNegative)) {
            throw new IllegalArgumentException("Invalid Nexus HTTP retry configuration.");
        }
        this.urls = urls;
        this.client = HttpClient.newBuilder().connectTimeout(connectTimeout).followRedirects(HttpClient.Redirect.NEVER).build();
        this.responseTimeout = responseTimeout;
        this.totalTimeout = totalTimeout;
        this.attempts = attempts;
        this.delays = List.of(delays);
    }

    long deadline() {
        return System.nanoTime() + totalTimeout.toNanos();
    }

    HttpResponse<byte[]> get(URI base, String resource, String authorization, long deadline)
            throws IOException, InterruptedException {
        URI endpoint = urls.endpoint(base, resource);
        for (int attempt = 0; ; attempt++) {
            Duration delay = delays.get(Math.min(attempt, delays.size() - 1));
            try {
                var response = send(endpoint, authorization, deadline);
                if (attempt + 1 == attempts || !List.of(429, 502, 503, 504).contains(response.statusCode())) {
                    return response;
                }
                delay = retryAfter(response, delay);
                if (delay.compareTo(Duration.ofNanos(deadline - System.nanoTime())) >= 0) {
                    return response;
                }
            } catch (IOException failure) {
                if (attempt + 1 == attempts || failure instanceof InvalidResponse || hasTlsFailure(failure)) {
                    throw failure;
                }
            }
            if (delay.compareTo(Duration.ofNanos(deadline - System.nanoTime())) >= 0) {
                throw new HttpTimeoutException("Nexus operation deadline reached.");
            }
            Thread.sleep(delay);
        }
    }

    private HttpResponse<byte[]> send(URI endpoint, String authorization, long deadline)
            throws IOException, InterruptedException {
        long budget = remaining(deadline);
        var request = HttpRequest.newBuilder(endpoint).GET().header("Accept", "application/json")
                .timeout(Duration.ofNanos(Math.min(responseTimeout.toNanos(), budget)));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        var pending = client.sendAsync(request.build(), info -> {
            if (info.statusCode() != 200) {
                return HttpResponse.BodySubscribers.replacing(new byte[0]);
            }
            return new LimitedBody();
        });
        try {
            return pending.get(Math.min(responseTimeout.toNanos(), remaining(deadline)), TimeUnit.NANOSECONDS);
        } catch (TimeoutException failure) {
            throw new HttpTimeoutException("Nexus response deadline reached.");
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof IOException io) {
                throw io;
            }
            throw new InvalidResponse();
        } finally {
            pending.cancel(true);
        }
    }

    static boolean hasTlsFailure(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SSLException) {
                return true;
            }
        }
        return false;
    }

    private static long remaining(long deadline) throws HttpTimeoutException {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0) {
            throw new HttpTimeoutException("Nexus operation deadline reached.");
        }
        return nanos;
    }

    private static Duration retryAfter(HttpResponse<?> response, Duration fallback) {
        String value = response.headers().firstValue("Retry-After").orElse("").strip();
        try {
            if (value.matches("[0-9]+")) {
                return Duration.ofSeconds(Math.min(Long.parseLong(value), Integer.MAX_VALUE));
            }
            Duration delay = Duration.between(ZonedDateTime.now(ZoneOffset.UTC),
                    ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME));
            return delay.isNegative() ? Duration.ZERO : delay;
        } catch (DateTimeParseException | NumberFormatException ignored) {
            return fallback;
        }
    }

    static final class InvalidResponse extends IOException {}

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long bytes;

        @Override public CompletionStage<byte[]> getBody() {
            return delegate.getBody();
        }

        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            delegate.onSubscribe(value);
        }

        @Override public void onNext(List<ByteBuffer> buffers) {
            bytes += buffers.stream().mapToLong(ByteBuffer::remaining).sum();
            if (bytes > MAX_RESPONSE_BYTES) {
                subscription.cancel();
                delegate.onError(new InvalidResponse());
                return;
            }
            delegate.onNext(buffers);
        }

        @Override public void onError(Throwable error) {
            delegate.onError(error);
        }

        @Override public void onComplete() {
            delegate.onComplete();
        }
    }
}
