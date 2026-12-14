package com.aistudio.localworker;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Signed calls of one Worker instance to the backend's loopback listener. */
public final class LocalWorkerClient {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .proxy(java.net.ProxySelector.of(null)).build();
    private final JsonMapper json;
    private final int port;
    private final byte[] key;
    private final String instance;
    private final AtomicLong sequence = new AtomicLong();

    public LocalWorkerClient(JsonMapper json, int port, byte[] key, String instance) {
        this.json = json;
        this.port = port;
        this.key = key;
        this.instance = instance;
    }

    public String instance() {
        return instance;
    }

    /** Posts one call; a refusal or transport failure is an IOException and nothing is retried here. */
    public synchronized JsonNode call(String name, Map<String, ?> body) throws IOException, InterruptedException {
        byte[] bytes = json.writeValueAsBytes(body);
        String path = LocalWorkerProtocol.PREFIX + name;
        long seq = sequence.incrementAndGet();
        long time = System.currentTimeMillis();
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header(LocalWorkerProtocol.INSTANCE, instance)
                .header(LocalWorkerProtocol.SEQUENCE, Long.toString(seq))
                .header(LocalWorkerProtocol.TIME, Long.toString(time))
                .header(LocalWorkerProtocol.SIGNATURE, LocalWorkerProtocol.sign(key, "POST", path, seq, time, bytes))
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IOException(name + " refused: " + response.statusCode() + " "
                    + new String(response.body(), StandardCharsets.UTF_8));
        }
        return json.readTree(response.body());
    }
}
