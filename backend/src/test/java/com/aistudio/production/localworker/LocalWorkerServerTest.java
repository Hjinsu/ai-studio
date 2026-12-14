package com.aistudio.production.localworker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.aistudio.localworker.LocalWorkerProtocol;

import tools.jackson.databind.json.JsonMapper;

/** V2-05C design 4-2: being on the loopback is not trusted; every refusal happens before the hub is reached. */
class LocalWorkerServerTest {
    private final LocalWorkerHub hub = mock(LocalWorkerHub.class);
    private final LocalWorkerServer server = new LocalWorkerServer(hub, JsonMapper.builder().build(),
            System::currentTimeMillis);
    private final byte[] secret = new byte[32];
    private final String instance = UUID.randomUUID().toString();
    private byte[] key;
    private int port;
    private long seq;

    @BeforeEach
    void start() throws IOException {
        new SecureRandom().nextBytes(secret);
        port = server.start();
        server.expect(secret);
        key = LocalWorkerProtocol.sessionKey(secret, instance);
        when(hub.claim(anyString())).thenReturn(null);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void aSignedSessionBindsTheInstanceAndItsCallsReachTheHub() throws IOException {
        assertThat(call("session", instance, key, ++seq, now(), "{}", host(), null)).startsWith("HTTP/1.1 200");
        assertThat(call("claim", instance, key, ++seq, now(), "{}", host(), null)).contains("\"task\":null");
        verify(hub).claim(instance);
    }

    @Test
    void aRealSessionNegotiatesOnlyTheServerModeWithoutStartingAnyChild() throws IOException {
        try (var real = new LocalWorkerServer(hub, JsonMapper.builder().build(), System::currentTimeMillis, "REAL")) {
            port = real.start();
            real.expect(secret);
            assertThat(call("session", instance, key, ++seq, now(), "{}", host(), null))
                    .startsWith("HTTP/1.1 200").contains("\"roleMode\":\"REAL\"");
            assertThat(call("claim", instance, key, ++seq, now(), "{}", host(), null)).contains("\"task\":null");
        }
    }

    @Test
    void theStartSecretOpensOneSessionOnly() throws IOException {
        call("session", instance, key, ++seq, now(), "{}", host(), null);
        String other = UUID.randomUUID().toString();
        assertThat(call("session", other, LocalWorkerProtocol.sessionKey(secret, other), 1, now(), "{}", host(), null))
                .startsWith("HTTP/1.1 401").contains("NO_START_SECRET");
    }

    @Test
    void aReplayedOrReorderedCallIsRefused() throws IOException {
        call("session", instance, key, ++seq, now(), "{}", host(), null);
        long time = now();
        assertThat(call("claim", instance, key, 5, time, "{}", host(), null)).startsWith("HTTP/1.1 200");
        assertThat(call("claim", instance, key, 5, time, "{}", host(), null)).contains("REPLAY");
        assertThat(call("claim", instance, key, 4, now(), "{}", host(), null)).contains("REPLAY");
    }

    @Test
    void wrongKeyAlteredBodyStaleTimeOtherInstanceBrowserOriginAndForeignHostAreRefused() throws IOException {
        call("session", instance, key, ++seq, now(), "{}", host(), null);
        byte[] wrong = LocalWorkerProtocol.sessionKey(new byte[32], instance);
        assertThat(call("claim", instance, wrong, ++seq, now(), "{}", host(), null)).contains("SIGNATURE");
        assertThat(raw("claim", instance, key, ++seq, now(), "{}", "{\"x\":1}", host(), null)).contains("SIGNATURE");
        assertThat(call("claim", instance, key, ++seq, now() - 120_000, "{}", host(), null)).contains("STALE");
        String other = UUID.randomUUID().toString();
        assertThat(call("claim", other, LocalWorkerProtocol.sessionKey(secret, other), ++seq, now(), "{}", host(), null))
                .contains("INSTANCE");
        assertThat(call("claim", instance, key, ++seq, now(), "{}", host(), "http://evil.example")).contains("ORIGIN");
        assertThat(call("claim", instance, key, ++seq, now(), "{}", "localhost:" + port, null)).contains("ORIGIN");
        verify(hub, never()).claim(anyString());
    }

    @Test
    void aNewStartEndsTheEarlierInstanceAtOnce() throws IOException {
        call("session", instance, key, ++seq, now(), "{}", host(), null);
        byte[] next = new byte[32];
        new SecureRandom().nextBytes(next);
        server.expect(next);
        assertThat(call("claim", instance, key, ++seq, now(), "{}", host(), null)).contains("INSTANCE");
    }

    private String host() {
        return "127.0.0.1:" + port;
    }

    private static long now() {
        return System.currentTimeMillis();
    }

    private String call(String name, String caller, byte[] signingKey, long sequence, long time, String body,
            String host, String origin) throws IOException {
        return raw(name, caller, signingKey, sequence, time, body, body, host, origin);
    }

    /** One HTTP/1.1 request over a plain socket, so Host and Origin are exactly what the test sends. */
    private String raw(String name, String caller, byte[] signingKey, long sequence, long time, String signedBody,
            String sentBody, String host, String origin) throws IOException {
        String path = LocalWorkerProtocol.PREFIX + name;
        byte[] body = sentBody.getBytes(StandardCharsets.UTF_8);
        String signature = LocalWorkerProtocol.sign(signingKey, "POST", path, sequence, time,
                signedBody.getBytes(StandardCharsets.UTF_8));
        StringBuilder request = new StringBuilder("POST " + path + " HTTP/1.1\r\nHost: " + host + "\r\n");
        if (origin != null) {
            request.append("Origin: ").append(origin).append("\r\n");
        }
        request.append(LocalWorkerProtocol.INSTANCE).append(": ").append(caller).append("\r\n")
                .append(LocalWorkerProtocol.SEQUENCE).append(": ").append(sequence).append("\r\n")
                .append(LocalWorkerProtocol.TIME).append(": ").append(time).append("\r\n")
                .append(LocalWorkerProtocol.SIGNATURE).append(": ").append(signature).append("\r\n")
                .append("Content-Type: application/json\r\nContent-Length: ").append(body.length)
                .append("\r\nConnection: close\r\n\r\n");
        try (Socket socket = new Socket("127.0.0.1", port)) {
            OutputStream out = socket.getOutputStream();
            out.write(request.toString().getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
            InputStream in = socket.getInputStream();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
