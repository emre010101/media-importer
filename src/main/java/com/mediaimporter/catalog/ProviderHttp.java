package com.mediaimporter.catalog;

import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
class ProviderHttp {
    static final class Failure extends RuntimeException {
        private final int status;
        Failure(int status) { this.status = status; }
        int status() { return status; }
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper json;

    ProviderHttp(ObjectMapper json) {
        this.json = json;
    }

    static URI uri(String base, String path, Map<String, ?> params) {
        var builder = UriComponentsBuilder.fromUriString(base).path(path);
        Map<String, Object> values = new java.util.LinkedHashMap<>();
        params.forEach((key, value) -> {
            Iterable<?> entries = value instanceof Iterable<?> collection ? collection : List.of(value);
            for (Object entry : entries) {
                String name = "p" + values.size();
                builder.queryParam(key, "{" + name + "}");
                values.put(name, entry);
            }
        });
        return builder.encode().buildAndExpand(values).toUri();
    }

    JsonNode json(URI uri, Duration timeout, String... headers) {
        HttpResponse<byte[]> response = get(uri, timeout, 2 * 1024 * 1024, headers);
        if (response.statusCode() != 200) throw new Failure(response.statusCode());
        try {
            return json.readTree(response.body());
        } catch (RuntimeException e) {
            throw new Failure(502);
        }
    }

    HttpResponse<byte[]> get(URI uri, Duration timeout, int maxBytes, String... headers) {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(timeout);
            if (headers.length > 0) request.headers(headers);
            var pending = http.sendAsync(request.GET().build(), info -> new LimitedBody(maxBytes));
            try {
                return pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException | InterruptedException e) {
                pending.cancel(true);
                throw e;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure(503);
        } catch (TimeoutException e) {
            throw new Failure(504);
        } catch (ExecutionException | IllegalArgumentException e) {
            throw new Failure(502);
        }
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final int limit;
        private Flow.Subscription subscription;

        private LimitedBody(int limit) { this.limit = limit; }

        @Override public CompletionStage<byte[]> getBody() { return result; }

        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            value.request(1);
        }

        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > limit - bytes.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new IOException("Provider response exceeded size limit"));
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }

        @Override public void onError(Throwable error) { result.completeExceptionally(error); }
        @Override public void onComplete() { result.complete(bytes.toByteArray()); }
    }
}
