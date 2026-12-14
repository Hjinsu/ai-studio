package com.aistudio.production.localworker;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aistudio.localworker.LocalWorkerProtocol;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The loopback listener of the local Worker (V2-05C design 4-2): a listener of its own on 127.0.0.1 and a random port,
 * apart from the admin web. Being local is not trusted: a call needs the session key derived from the one-time start
 * secret, a sequence that only grows, a fresh time, the exact Host and no browser Origin. The first signed call binds
 * the Worker instance and the secret is forgotten; another instance needs a new secret from a new start.
 */
public class LocalWorkerServer implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(LocalWorkerServer.class);

    private final LocalWorkerHub hub;
    private final JsonMapper json;
    private final LongSupplier clock;
    private final String mode;
    private HttpServer server;
    private byte[] secret;
    private String instance;
    private byte[] key;
    private long sequence;

    LocalWorkerServer(LocalWorkerHub hub, JsonMapper json, LongSupplier clock) {
        this(hub, json, clock, "FAKE");
    }

    LocalWorkerServer(LocalWorkerHub hub, JsonMapper json, LongSupplier clock, String mode) {
        this.hub = hub;
        this.mode = mode;
        this.json = json;
        this.clock = clock;
    }

    synchronized int start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16);
        server.createContext(LocalWorkerProtocol.PREFIX, this::handle);
        server.setExecutor(Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "local-worker-api");
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
        return port();
    }

    synchronized int port() {
        return server.getAddress().getPort();
    }

    /** A new start: the earlier instance and its key stop working at once. */
    synchronized void expect(byte[] startSecret) {
        if (secret != null) {
            Arrays.fill(secret, (byte) 0);
        }
        secret = startSecret.clone();
        if (key != null) {
            Arrays.fill(key, (byte) 0);
        }
        instance = null;
        key = null;
        sequence = 0;
    }

    @Override
    public synchronized void close() {
        if (server != null) {
            server.stop(0);
        }
        expect(new byte[0]);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            int status;
            Object body;
            try {
                body = dispatch(exchange);
                status = 200;
            } catch (Refused refused) {
                status = refused.status;
                body = Map.of("error", refused.getMessage());
            } catch (IllegalArgumentException invalid) {
                status = 400;
                body = Map.of("error", "INVALID");
            } catch (RuntimeException e) {
                log.warn("Local Worker call failed", e);
                status = 500;
                body = Map.of("error", "FAILED");
            }
            byte[] bytes = json.writeValueAsBytes(body);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    static final class Refused extends RuntimeException {
        final int status;

        Refused(int status, String code) {
            super(code, null, false, false);
            this.status = status;
        }
    }

    private Object dispatch(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            throw new Refused(405, "METHOD");
        }
        if (!exchange.getRemoteAddress().getAddress().isLoopbackAddress()) {
            throw new Refused(403, "NOT_LOOPBACK");
        }
        var headers = exchange.getRequestHeaders();
        if (headers.containsKey("Origin") || !("127.0.0.1:" + port()).equals(headers.getFirst("Host"))) {
            throw new Refused(403, "ORIGIN");
        }
        byte[] body = read(exchange.getRequestBody());
        String path = exchange.getRequestURI().getRawPath();
        return dispatchSigned(path, body, headers);
    }

    private synchronized Object dispatchSigned(String path, byte[] body, com.sun.net.httpserver.Headers headers) {
        String name = path.substring(LocalWorkerProtocol.PREFIX.length());
        String caller = authenticate(headers.getFirst(LocalWorkerProtocol.INSTANCE),
                headers.getFirst(LocalWorkerProtocol.SEQUENCE), headers.getFirst(LocalWorkerProtocol.TIME),
                headers.getFirst(LocalWorkerProtocol.SIGNATURE), path, body, "session".equals(name));
        JsonNode in = json.readTree(body.length == 0 ? "{}".getBytes(StandardCharsets.UTF_8) : body);
        Map<String, Object> out = new LinkedHashMap<>();
        switch (name) {
            case "session" -> {
                hub.forgetInstance(caller);
                out.put("instance", caller);
                out.put("roleMode", mode);
            }
            case "claim" -> out.put("task", hub.claim(caller));
            case "begin" -> {
                String engine = hub.start(caller, text(in, "token"), role(in));
                out.put("allowed", engine != null);
                if (engine != null) {
                    out.put("engine", engine);
                    String model = hub.visionModel(caller, text(in, "token"), engine);
                    if (model != null) {
                        out.put("model", model); // the approved Vision model of the AI that runs this review
                    }
                }
            }
            case "ended" -> {
                hub.ended(caller, text(in, "token"), role(in), text(in, "exit"));
                out.put("ok", true);
            }
            case "submitted" -> out.put("status", hub.submitted(caller, text(in, "token")));
            case "renew" -> out.put("cancelled", hub.renew(caller, text(in, "token")));
            case "defer" -> {
                hub.defer(caller, text(in, "token"), text(in, "reason"));
                out.put("ok", true);
            }
            default -> throw new Refused(404, "UNKNOWN_CALL");
        }
        return out;
    }

    /** @return the authenticated instance */
    synchronized String authenticate(String caller, String seqText, String timeText, String signature, String path,
            byte[] body, boolean session) {
        if (caller == null || !caller.matches("[0-9a-f-]{36}") || seqText == null || timeText == null) {
            throw new Refused(401, "UNSIGNED");
        }
        long seq;
        long time;
        try {
            seq = Long.parseLong(seqText);
            time = Long.parseLong(timeText);
        } catch (NumberFormatException e) {
            throw new Refused(401, "UNSIGNED");
        }
        if (Math.abs(clock.getAsLong() - time) > LocalWorkerProtocol.WINDOW_MILLIS) {
            throw new Refused(401, "STALE");
        }
        if (session) {
            if (secret == null || secret.length == 0 || instance != null) {
                throw new Refused(401, "NO_START_SECRET");
            }
            byte[] candidate = LocalWorkerProtocol.sessionKey(secret, caller);
            if (!LocalWorkerProtocol.verify(candidate, "POST", path, seq, time, body, signature)) {
                throw new Refused(401, "SIGNATURE");
            }
            Arrays.fill(secret, (byte) 0);
            secret = null; // one-time: a copy of the start secret cannot open a second session
            instance = caller;
            key = candidate;
            sequence = seq;
            return caller;
        }
        if (instance == null || !MessageDigest.isEqual(instance.getBytes(StandardCharsets.US_ASCII),
                caller.getBytes(StandardCharsets.US_ASCII))) {
            throw new Refused(401, "INSTANCE");
        }
        if (!LocalWorkerProtocol.verify(key, "POST", path, seq, time, body, signature)) {
            throw new Refused(401, "SIGNATURE");
        }
        if (seq <= sequence) {
            throw new Refused(401, "REPLAY");
        }
        sequence = seq;
        return caller;
    }

    private static byte[] read(InputStream in) throws IOException {
        byte[] bytes = in.readNBytes(LocalWorkerProtocol.MAX_BODY + 1);
        if (bytes.length > LocalWorkerProtocol.MAX_BODY) {
            throw new Refused(413, "TOO_LARGE");
        }
        return bytes;
    }

    private static String text(JsonNode in, String field) {
        String value = in.path(field).asString("");
        if (value.isEmpty() || value.length() > 200) {
            throw new IllegalArgumentException(field);
        }
        return value;
    }

    private static String role(JsonNode in) {
        String role = text(in, "role");
        if (!role.equals("CLAUDE") && !role.equals("CODEX")) {
            throw new IllegalArgumentException("role");
        }
        return role;
    }
}
