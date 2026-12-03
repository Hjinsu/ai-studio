package com.aistudio.production.media.provider;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * Minimal HTTP boundary for media suppliers. One call is one request: there are no retries and redirects are never
 * followed, so a timeout or transport error surfaces to the caller, which records it as an unknown outcome.
 * Response bodies are read with a hard byte bound.
 */
public interface ProviderHttp {
    record Call(String method, URI uri, Map<String, String> headers, byte[] body, Duration timeout, long maxBytes) {
        public Call {
            Objects.requireNonNull(method);
            Objects.requireNonNull(uri);
            headers = Map.copyOf(headers);
            Objects.requireNonNull(timeout);
            if (!"https".equals(uri.getScheme()) || maxBytes < 1) {
                throw new IllegalArgumentException("Supplier calls require HTTPS and a response bound");
            }
        }
    }

    record Reply(int status, String contentType, byte[] body) {}

    /** Thrown when the request may have reached the supplier but no complete reply was received. */
    final class Indeterminate extends IOException {
        public Indeterminate(String message, Throwable cause) {
            super(message, cause);
        }
    }

    Reply send(Call call) throws Indeterminate;

    /** JDK client: HTTP/1.1, no redirects, connect timeout and per-request timeout, bounded read. */
    final class Jdk implements ProviderHttp {
        private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(15)).version(HttpClient.Version.HTTP_1_1).build();

        @Override
        public Reply send(Call call) throws Indeterminate {
            var builder = HttpRequest.newBuilder(call.uri()).timeout(call.timeout());
            call.headers().forEach(builder::header);
            builder.method(call.method(), call.body() == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofByteArray(call.body()));
            try {
                HttpResponse<InputStream> response = client.send(builder.build(),
                        HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream in = response.body()) {
                    byte[] bytes = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, call.maxBytes() + 1));
                    if (bytes.length > call.maxBytes()) {
                        throw new Indeterminate("Supplier reply exceeds its bound", null);
                    }
                    return new Reply(response.statusCode(),
                            response.headers().firstValue("content-type").orElse(""), bytes);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Indeterminate("Supplier call interrupted", e);
            } catch (IOException e) {
                throw e instanceof Indeterminate indeterminate ? indeterminate
                        : new Indeterminate("Supplier call did not complete", e);
            }
        }
    }
}
