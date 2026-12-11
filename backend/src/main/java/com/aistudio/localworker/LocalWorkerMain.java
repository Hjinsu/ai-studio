package com.aistudio.localworker;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.WorkerExchange;
import com.aistudio.production.worker.WorkerEnvelopes;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The local Worker process (V2-05C design 4-2): started by the backend with a one-time secret on its standard input,
 * it holds no data source, Flyway, provider bean or key. It asks the backend for one job at a time, runs the Claude
 * and Codex roles as CLI children selected by the server session, publishes their envelopes into the exchange folder and
 * tells the backend, which reads the files itself and adopts them under its own rules. When standard input closes
 * (the backend ended) it stops its children and exits.
 *
 * <p>Arguments: {@code --port}, {@code --exchange-root}, {@code --java}, {@code --classpath-file} (a Java argument
 * file with the class path), {@code --launcher plain|boot}, optional
 * {@code --poll-ms} (5000), {@code --cli-timeout-ms} (120000), {@code --fake-verdict}, {@code --fake-fault}, {@code --fake-edit-verdict}.
 */
public final class LocalWorkerMain {
    private static final JsonMapper CODEC = JsonMapper.builder().build();
    private final JsonMapper json = CODEC;
    private final LocalWorkerClient client;
    private final Path exchange;
    /** The exchange subfolder that keeps every CLI answer as received. */
    static final String ANSWERS = "workerAnswers";
    @FunctionalInterface
    interface RoleRunner {
        /**
         * @param role the slot: CLAUDE authors, CODEX reviews
         * @param engine the AI that runs the slot (V28); the backend chose it when the slot began
         */
        CliRunner.Result run(String role, String engine, Map<String, ?> job,
                java.util.function.BooleanSupplier cancelled) throws InterruptedException;

        /** The slot runs on its own AI, as before V28. */
        default CliRunner.Result run(String role, Map<String, ?> job, java.util.function.BooleanSupplier cancelled)
                throws InterruptedException {
            return run(role, role, job, cancelled);
        }
    }

    private final RoleRunner roles;
    private final long pollMillis;
    private final boolean real;
    private final AtomicBoolean stopping = new AtomicBoolean();

    LocalWorkerMain(LocalWorkerClient client, Path exchange, RoleRunner roles, long pollMillis, boolean real) {
        this.client = client;
        this.exchange = exchange;
        this.roles = roles;
        this.pollMillis = pollMillis;
        this.real = real;
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> options = options(args);
        var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.US_ASCII));
        String line = reader.readLine();
        if (line == null || line.isBlank()) {
            System.err.println("LOCAL_WORKER_NO_SECRET");
            System.exit(2);
        }
        byte[] secret = Base64.getDecoder().decode(line.trim());
        String instance = UUID.randomUUID().toString();
        var client = new LocalWorkerClient(JsonMapper.builder().build(), Integer.parseInt(options.get("port")),
                LocalWorkerProtocol.sessionKey(secret, instance), instance);
        Arrays.fill(secret, (byte) 0);
        String authorizedMode = client.call("session", Map.of()).path("roleMode").asString();
        String requestedMode = options.getOrDefault("role-mode", "FAKE");
        var runner = new CliRunner(Long.parseLong(options.getOrDefault("cli-timeout-ms", "120000")));
        var worker = new LocalWorkerMain(client, Path.of(options.get("exchange-root")).toRealPath(),
                roleRunner(requestedMode, authorizedMode, options, runner),
                Long.parseLong(options.getOrDefault("poll-ms", "5000")), "REAL".equals(authorizedMode));
        Thread watch = new Thread(() -> {
            try {
                while (reader.read() != -1) {
                    // the backend keeps the pipe open while it runs
                }
            } catch (IOException ignored) {
                // closed
            }
            worker.stopping.set(true);
        }, "local-worker-parent");
        watch.setDaemon(true);
        watch.start();
        System.out.println("LOCAL_WORKER_READY " + instance);
        worker.loop();
        System.exit(0);
    }

    static RoleRunner roleRunner(String requestedMode, String authorizedMode, Map<String, String> options,
            CliRunner runner) {
        if (!requestedMode.equals(authorizedMode)) {
            throw new IllegalStateException("Worker role mode was not authorized by the server");
        }
        var codec = JsonMapper.builder().build();
        if ("REAL".equals(requestedMode) && CliRunner.WINDOWS) {
            // every answer is kept as received under the exchange folder before it is read (2026-12-10)
            return new SubscriptionCli(codec, cliPin(options, "claude"), cliPin(options, "codex"),
                    cliPin(options, "codex-node"), SubscriptionCli.Child.of(runner),
                    options.containsKey("exchange-root") ? Path.of(options.get("exchange-root")).resolve(ANSWERS) : null,
                    "true".equals(options.get("structured-output")));
        }
        if (!"FAKE".equals(requestedMode)) {
            throw new IllegalStateException("Unsupported Worker role mode");
        }
        List<String> cli = new ArrayList<>("boot".equals(options.get("launcher"))
                ? List.of(options.get("java"), "-Dloader.main=" + FakeCli.class.getName(),
                        "@" + options.get("classpath-file"), "org.springframework.boot.loader.launch.PropertiesLauncher")
                : List.of(options.get("java"), "@" + options.get("classpath-file"), FakeCli.class.getName()));
        cli.addAll(List.of("--verdict", options.getOrDefault("fake-verdict", "PASS"),
                "--fault", options.getOrDefault("fake-fault", "none"),
                "--edit-verdict", options.getOrDefault("fake-edit-verdict", "PASS")));
        return (role, engine, job, cancelled) -> runner.run(cli, codec.writeValueAsBytes(job), cancelled);
    }

    private static SubscriptionCli.Pin cliPin(Map<String, String> options, String name) {
        return new SubscriptionCli.Pin(Path.of(options.getOrDefault(name + "-path", "")),
                options.get(name + "-sha256"));
    }

    void loop() throws InterruptedException {
        while (!stopping.get()) {
            boolean worked;
            try {
                worked = once();
            } catch (IOException e) {
                System.err.println("LOCAL_WORKER_CALL_FAILED " + e.getMessage());
                worked = false;
            }
            if (!worked) {
                for (long waited = 0; waited < pollMillis && !stopping.get(); waited += 100) {
                    Thread.sleep(100);
                }
            }
        }
    }

    /** One claimed job, or false when there was none. */
    boolean once() throws IOException, InterruptedException {
        JsonNode task = client.call("claim", Map.of()).path("task");
        if (task.isNull() || task.isMissingNode()) {
            return false;
        }
        String token = task.path("token").asString();
        String name = task.path("requestFile").asString();
        if ("VISION".equals(task.path("kind").asString(""))) {
            return vision(task, token, name);
        }
        if ("EDIT".equals(task.path("kind").asString(""))) {
            return edit(task, token, name);
        }
        if (!name.matches("[0-9]+-[0-9]+-[0-9]+\\.json")) {
            client.call("defer", Map.of("token", token, "reason", "REQUEST_FILE_NAME"));
            return true;
        }
        byte[] requestBytes;
        try {
            requestBytes = read(exchange.resolve("requestScript").resolve(name));
        } catch (IOException e) {
            client.call("defer", Map.of("token", token, "reason", "REQUEST_FILE_MISSING"));
            return true;
        }
        if (!LocalWorkerProtocol.sha256(requestBytes).equals(task.path("requestSha256").asString())) {
            client.call("defer", Map.of("token", token, "reason", "REQUEST_FILE_MISMATCH"));
            return true;
        }
        String requestText = new String(requestBytes, StandardCharsets.UTF_8);
        if (!guidanceIntact(requestText)) {
            client.call("defer", Map.of("token", token, "reason", "REQUEST_FILE_MISMATCH"));
            return true;
        }
        var cancelled = new AtomicBoolean();
        ScheduledExecutorService renewals = Executors.newSingleThreadScheduledExecutor();
        renewals.scheduleAtFixedRate(() -> {
            try {
                if (client.call("renew", Map.of("token", token)).path("cancelled").asBoolean(false)) {
                    cancelled.set(true);
                }
            } catch (Exception e) {
                cancelled.set(true); // no confirmed lease: stop rather than run on
            }
        }, 5, 5, TimeUnit.SECONDS);
        try {
            String draft = role(token, "CLAUDE", Map.of("role", "CLAUDE", "request", requestText), cancelled, name);
            if (draft == null) {
                return true;
            }
            String review = role(token, "CODEX", Map.of("role", "CODEX", "request", requestText, "draft", draft),
                    cancelled, name);
            if (review == null) {
                return true;
            }
            WorkerExchange.Identity identity = identity(json.readTree(requestText).path("identity"));
            String draftEnvelope;
            String reviewEnvelope;
            try {
                draftEnvelope = WorkerEnvelopes.writeDraft(identity, draft, json);
                reviewEnvelope = WorkerEnvelopes.writeReview(identity, CanonicalJson.sha256Hex(draft), review, json);
            } catch (RuntimeException invalid) {
                client.call("defer", Map.of("token", token, "reason", "RESULT_INVALID"));
                return true;
            }
            publish(exchange.resolve("draftScript").resolve(name), draftEnvelope);
            publish(exchange.resolve("resultScript").resolve(name), reviewEnvelope);
            client.call("submitted", Map.of("token", token));
            return true;
        } finally {
            renewals.shutdownNow();
        }
    }

    private boolean vision(JsonNode task, String token, String name) throws IOException, InterruptedException {
        if (!real || !name.matches("[0-9]+-1-[0-9]+\\.json")) {
            client.call("defer", Map.of("token", token, "reason", "REQUEST_FILE_NAME"));
            return true;
        }
        byte[] request;
        try {
            request = read(exchange.resolve("visionRequest").resolve(name));
        } catch (IOException missing) {
            client.call("defer", Map.of("token", token, "reason", "REQUEST_FILE_MISSING"));
            return true;
        }
        String hash = LocalWorkerProtocol.sha256(request);
        long requestId = task.path("requestId").asLong();
        if (requestId <= 0 || !hash.equals(task.path("requestSha256").asString())) {
            client.call("defer", Map.of("token", token, "reason", "REQUEST_FILE_MISMATCH"));
            return true;
        }
        var cancelled = new AtomicBoolean();
        var renewals = Executors.newSingleThreadScheduledExecutor();
        renewals.scheduleAtFixedRate(() -> {
            try {
                if (client.call("renew", Map.of("token", token)).path("cancelled").asBoolean(true)) {
                    cancelled.set(true);
                }
            } catch (Exception e) {
                cancelled.set(true);
            }
        }, 5, 5, TimeUnit.SECONDS);
        try {
            var job = Map.<String, Object>of("kind", "VISION", "request", new String(request, StandardCharsets.UTF_8),
                    "inputSha256", hash, "imageDirectory", exchange.resolve("visionAssets").resolve(requestId + "-" + hash));
            String result = editRole(token, "CODEX", job, cancelled, name);
            if (result != null) {
                publish(exchange.resolve("visionResult").resolve(name), result);
                var submission = Map.of("token", token);
                try {
                    client.call("submitted", submission);
                } catch (java.net.http.HttpTimeoutException unavailable) {
                    client.call("submitted", submission);
                }
            }
            return true;
        } finally {
            renewals.shutdownNow();
        }
    }

    /**
     * An edit task (design 7-4): Claude writes the edit plan for the request file and Codex reviews it (IMPL8); the backend reads the plan
     * file itself, validates it and applies it.
     */
    private boolean edit(JsonNode task, String token, String name) throws IOException, InterruptedException {
        if (!name.matches("[0-9]+-[0-9]+-[0-9]+\\.json")) {
            client.call("defer", Map.of("token", token, "reason", "REQUEST_FILE_NAME"));
            return true;
        }
        int revision = Integer.parseInt(name.split("-")[1]);
        byte[] requestBytes;
        try {
            requestBytes = read(exchange.resolve("editRequest").resolve(name));
        } catch (IOException e) {
            client.call("defer", Map.of("token", token, "reason", "REQUEST_FILE_MISSING"));
            return true;
        }
        String sha = LocalWorkerProtocol.sha256(requestBytes);
        if (!sha.equals(task.path("requestSha256").asString())) {
            client.call("defer", Map.of("token", token, "reason", "REQUEST_FILE_MISMATCH"));
            return true;
        }
        var cancelled = new AtomicBoolean();
        ScheduledExecutorService renewals = Executors.newSingleThreadScheduledExecutor();
        renewals.scheduleAtFixedRate(() -> {
            try {
                if (client.call("renew", Map.of("token", token)).path("cancelled").asBoolean(false)) {
                    cancelled.set(true);
                }
            } catch (Exception e) {
                cancelled.set(true);
            }
        }, 5, 5, TimeUnit.SECONDS);
        try {
            String requestText = new String(requestBytes, StandardCharsets.UTF_8);
            if (!guidanceIntact(requestText)) {
                client.call("defer", Map.of("token", token, "reason", "REQUEST_FILE_MISMATCH"));
                return true;
            }
            Map<String, Object> job = new java.util.LinkedHashMap<>();
            job.put("role", "CLAUDE");
            job.put("kind", "EDIT");
            job.put("request", requestText);
            job.put("inputSha256", sha);
            job.put("revision", revision);
            if (task.hasNonNull("feedback")) {
                job.put("feedback", task.path("feedback").asString());
            }
            String plan = editRole(token, "CLAUDE", job, cancelled, name);
            if (plan == null) {
                return true;
            }
            Map<String, Object> reviewJob = new java.util.LinkedHashMap<>(job);
            reviewJob.put("role", "CODEX");
            reviewJob.remove("feedback");
            reviewJob.put("plan", plan);
            String review = editRole(token, "CODEX", reviewJob, cancelled, name);
            if (review == null) {
                return true;
            }
            String envelope;
            try {
                envelope = reviewEnvelope(task.path("requestId").asLong(), revision, sha, plan, review);
            } catch (RuntimeException invalid) {
                client.call("defer", Map.of("token", token, "reason", "RESULT_INVALID"));
                return true;
            }
            publish(exchange.resolve("editResult").resolve(name), plan);
            publish(exchange.resolve("editReview").resolve(name), envelope);
            var submission = Map.of("token", token);
            try {
                client.call("submitted", submission);
            } catch (java.net.http.HttpTimeoutException unavailable) {
                // Reannounce the same immutable result with a fresh signed sequence. Never run the child again here.
                client.call("submitted", submission);
            }
            return true;
        } finally {
            renewals.shutdownNow();
        }
    }

    /** One role of an edit after the backend allows it; null when it did not end with a usable output. */
    private String editRole(String token, String role, Map<String, Object> job, AtomicBoolean cancelled, String name)
            throws IOException, InterruptedException {
        var begun = client.call("begin", Map.of("token", token, "role", role));
        if (!begun.path("allowed").asBoolean(false)) {
            return null;
        }
        Map<String, Object> run = job;
        if (begun.hasNonNull("model")) {
            // the approved Vision model of the AI the backend chose; Claude has no other source for it
            run = new java.util.LinkedHashMap<>(job);
            run.put("engineModel", begun.path("model").asString());
        }
        CliRunner.Result result = runApproved(token, role, begun.path("engine").asString(role), run, cancelled);
        try {
            publishAssessment(job, name, result);
        } catch (IOException | RuntimeException invalid) {
            result = new CliRunner.Result(CliRunner.Exit.FAILED, null, result.pid());
        }
        client.call("ended", Map.of("token", token, "role", role, "exit", result.exit().name(), "pid", result.pid()));
        return result.exit() == CliRunner.Exit.OK ? result.output() : null;
    }

    /**
     * {@code edit-review-1}: Codex's review as it returned it, bound to the SHA-256 of the exact plan bytes published
     * next to it. The backend checks the binding itself.
     */
    public static String reviewEnvelope(long requestId, int revision, String inputSha256, String plan, String review) {
        JsonNode parsed = CODEC.readTree(review);
        if (!parsed.isObject()) {
            throw new IllegalArgumentException("Review is not an object");
        }
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("schema", "edit-review-1");
        out.put("requestId", requestId);
        out.put("revision", revision);
        out.put("inputSha256", inputSha256);
        out.put("planSha256", LocalWorkerProtocol.sha256(plan.getBytes(StandardCharsets.UTF_8)));
        out.put("review", parsed);
        return CODEC.writeValueAsString(out);
    }

    /**
     * The request names the guidance or instructions it carries by version and SHA-256; a request whose text does not
     * match is never given to a CLI (Skill version and integrity, design 7-1).
     */
    static boolean guidanceIntact(String requestText) {
        JsonNode request;
        try {
            request = CODEC.readTree(requestText);
            var expert = com.aistudio.production.content.ExpertPrompts.fromEnvelope(request);
            String instructions = request.path("instructionsVersion").asString("");
            if (request.has("instructionsVersion")
                    && (expert != null ? !expert.version().equals(instructions)
                            : com.aistudio.production.content.ExpertPrompts.isVersion(instructions))) {
                return false;
            }
        } catch (RuntimeException unreadable) {
            return false;
        }
        if (request.has("guidance") || request.has("guidanceVersion")) {
            try {
                return com.aistudio.production.content.GuidancePacks
                        .editGuidance(request.path("guidanceVersion").asString(""))
                        .matches(request.path("guidance").asString(""), request.path("guidanceSha256").asString(""));
            } catch (com.aistudio.production.content.GuidancePacks.Invalid invalid) {
                return false;
            }
        }
        return !request.path("instructionsVersion").asString("").isBlank()
                && LocalWorkerProtocol.sha256(request.path("instructions").asString("")
                        .getBytes(StandardCharsets.UTF_8)).equals(request.path("instructionsSha256").asString(""));
    }

    /** Runs one role after the backend allows it; null when the role did not end with a usable output. */
    private String role(String token, String role, Map<String, String> job, AtomicBoolean cancelled, String name)
            throws IOException, InterruptedException {
        var begun = client.call("begin", Map.of("token", token, "role", role));
        if (!begun.path("allowed").asBoolean(false)) {
            return null;
        }
        CliRunner.Result result = runApproved(token, role, begun.path("engine").asString(role), job, cancelled);
        try {
            publishAssessment(job, name, result);
        } catch (IOException | RuntimeException invalid) {
            result = new CliRunner.Result(CliRunner.Exit.FAILED, null, result.pid());
        }
        client.call("ended", Map.of("token", token, "role", role, "exit", result.exit().name(), "pid", result.pid()));
        return result.exit() == CliRunner.Exit.OK ? result.output() : null;
    }

    /** @param engine the AI the backend chose for this slot; a backend before V28 sends none and the slot's own AI runs */
    private CliRunner.Result runApproved(String token, String role, String engine, Map<String, ?> job,
            AtomicBoolean cancelled) throws IOException, InterruptedException {
        if (real && client.call("renew", Map.of("token", token)).path("cancelled").asBoolean(true)) {
            return new CliRunner.Result(CliRunner.Exit.CANCELLED, null, -1);
        }
        return roles.run(role, engine, job, () -> stopping.get() || cancelled.get());
    }

    private void publishAssessment(Map<String, ?> job, String name, CliRunner.Result result) throws IOException {
        if (result.exit() != CliRunner.Exit.OK || result.assessment() == null) {
            return;
        }
        String kind = job.containsKey("kind") ? (String) job.get("kind") : "STAGE";
        if (!List.of("STAGE", "EDIT", "VISION").contains(kind)) {
            throw new IllegalArgumentException("Unknown quality assessment exchange");
        }
        publish(exchange.resolve("workerQuality").resolve(kind + "-" + name), CODEC.writeValueAsString(Map.of(
                "resultSha256", CanonicalJson.sha256Hex(result.output()),
                "assessment", CODEC.readTree(result.assessment()))));
    }

    private static WorkerExchange.Identity identity(JsonNode id) {
        return new WorkerExchange.Identity(id.path("schemaVersion").asInt(), id.path("jobId").asLong(),
                id.path("requestId").asLong(), id.path("stepId").asLong(),
                ProductionStage.valueOf(id.path("stage").asString()), id.path("attempt").asInt(),
                id.path("epoch").asLong(), id.path("inputSha256").asString(),
                id.path("selectionSha256").isNull() ? null : id.path("selectionSha256").asString());
    }

    private static byte[] read(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > CliRunner.MAX_OUTPUT) {
            throw new IOException("Unusable request file");
        }
        return Files.readAllBytes(file);
    }

    /** Atomic no-replace publication; the same bytes may be published again, other bytes never replace a file. */
    static void publish(Path target, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        Files.createDirectories(target.getParent());
        Path stage = Files.createTempFile(target.getParent(), ".worker-", ".tmp");
        try {
            try (FileChannel file = FileChannel.open(stage, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    file.write(buffer);
                }
                file.force(true);
            }
            try {
                Files.createLink(target, stage);
            } catch (FileAlreadyExistsException e) {
                if (!Arrays.equals(bytes, Files.readAllBytes(target))) {
                    throw new IOException("Conflicting envelope", e);
                }
            }
        } finally {
            Files.deleteIfExists(stage);
        }
    }

    static Map<String, String> options(String[] args) {
        var map = new java.util.HashMap<String, String>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            if (!args[i].startsWith("--")) {
                throw new IllegalArgumentException(args[i]);
            }
            map.put(args[i].substring(2), args[i + 1]);
        }
        for (String required : List.of("port", "exchange-root", "java", "classpath-file")) {
            if (!map.containsKey(required)) {
                throw new IllegalArgumentException("--" + required);
            }
        }
        return map;
    }
}
