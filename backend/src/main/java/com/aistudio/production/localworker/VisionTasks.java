package com.aistudio.production.localworker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.aistudio.localworker.LocalWorkerProtocol;
import com.aistudio.production.content.ExpertPrompts;
import com.aistudio.production.contract.MediaStageWork.Context;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.shared.db.BudgetControlLock;
import com.aistudio.shared.db.LockRetryingTransactions;

import tools.jackson.databind.json.JsonMapper;

/** Durable, separately approved, single-role image/frame exchanges. */
@Component
public class VisionTasks {
    public static final String KIND = "VISION";
    public static final String PENDING = "MEDIA_VISION_PENDING";
    public static final String SCHEMA = "media-vision-review-1";
    private static final int MAX_FILE = 16 * 1024 * 1024;
    private static final int MAX_BODY = 256 * 1024;
    private static final int MAX_IMAGES = 21;

    public record Attachment(String file, String sha256, Integer atMs) {}
    public record Image(byte[] bytes, Integer atMs) {}
    public record Input(String schema, String model, String stage, String kind, String mediaSha256,
            List<String> checks, List<String> notEvaluated, Map<String, Object> evidence, List<Attachment> attachments,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            ExpertPrompts.Selection expertPrompts) {
        public Input(String schema, String model, String stage, String kind, String mediaSha256,
                List<String> checks, List<String> notEvaluated, Map<String, Object> evidence, List<Attachment> attachments) {
            this(schema, model, stage, kind, mediaSha256, checks, notEvaluated, evidence, attachments, null);
        }
    }
    public record Result(String schema, String inputSha256, String verdict, Map<String, String> checks, String reason) {}
    public record Review(Input input, Result result, Integer qualityScore) {
        public Review(Input input, Result result) {
            this(input, result, null);
        }
    }
    record Task(long id, long requestId, String sha256, String input, String result) {}

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final RealWorkerApprovals approvals;
    private final LocalWorkerMapper worker;
    private final BudgetControlLock control;
    private final LockRetryingTransactions transactions;
    private final String model;
    private final Path exchange;

    VisionTasks(JdbcTemplate jdbc, JsonMapper json, RealWorkerApprovals approvals, LocalWorkerMapper worker,
            BudgetControlLock control, LockRetryingTransactions transactions,
            @Value("${ai-studio.local-worker.vision-model:}") String model,
            @Value("${ai-studio.production.worker.exchange-root:}") String exchange) {
        this.jdbc = jdbc;
        this.json = json;
        this.approvals = approvals;
        this.worker = worker;
        this.control = control;
        this.transactions = transactions;
        this.model = model;
        this.exchange = exchange.isBlank() ? null : Path.of(exchange).toAbsolutePath().normalize();
    }

    public boolean ready(long requestId) {
        return exchange != null && inputModel() != null && transactions.execute(() -> {
            control.shared();
            worker.lockRequest(requestId);
            worker.lock(requestId);
            return approvals.permitted(requestId, KIND, null, null, null, null);
        });
    }

    /**
     * The model recorded in the input: the approved Codex Vision model, or Claude's when only Claude may review Vision.
     * Codex runs a task only while its own model is approved; Claude always receives its model when its run begins.
     */
    private String inputModel() {
        if (model.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,95}")) {
            return model;
        }
        return approvals.visionModel(AiEngines.CLAUDE);
    }

    /** Returns the adopted verdict or makes exactly one immutable exchange visible after this step parks. */
    public Review request(Context context, String kind, String mediaSha256, List<String> checks, List<String> pending,
            Map<String, Object> evidence, List<Image> images) throws IOException {
        if (!ready(context.owner().requestId()) || images.isEmpty() || images.size() > MAX_IMAGES) {
            throw new IllegalStateException("Vision is not approved for this request");
        }
        Map<String, byte[]> files = new LinkedHashMap<>();
        var attachments = new java.util.ArrayList<Attachment>();
        for (Image image : images) {
            byte[] bytes = image.bytes();
            if (bytes.length < 8 || bytes.length > MAX_FILE || (image.atMs() != null && image.atMs() < 0)) {
                throw new IllegalArgumentException("Invalid Vision attachment");
            }
            String name = "image-%02d".formatted(files.size()) + (bytes[0] == (byte) 0xff ? ".jpg" : ".png");
            attachments.add(new Attachment(name, LocalWorkerProtocol.sha256(bytes), image.atMs()));
            files.put(name, bytes);
        }
        String policy = approvals.feature(context.owner().requestId()).policySha256();
        var scoped = new LinkedHashMap<>(evidence);
        scoped.put("executionPolicySha256", policy);
        var frozen = json.readTree(context.profileJson()).path("animation");
        if (frozen.isObject()) {
            scoped.put("channelDirection", frozen.path("channel").path("common").asString());
            scoped.put("visionDirection", frozen.path("channel").path("vision").asString());
            scoped.put("character", frozen.path("character"));
        }
        var request = new Input(SCHEMA, inputModel(), context.stage().name(), kind, mediaSha256,
                checks, pending, scoped, List.copyOf(attachments),
                ExpertPrompts.fromProfile(context.profileJson(), context.profileHash(), json));
        var input = PlanningJson.encode(request);
        if (input.json().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_BODY) {
            throw new IllegalArgumentException("Vision request is too large");
        }
        Path directory = directory(context.owner().requestId(), input.hash());
        for (var entry : files.entrySet()) {
            LocalWorkerHub.publish(directory.resolve(entry.getKey()), entry.getValue());
        }
        long id = context.owner().requestId();
        return transactions.execute(() -> {
            control.shared();
            worker.lockRequest(id);
            worker.lock(id);
            if (worker.leaseHeld(id, context.owner().leaseOwner(), context.owner().leaseEpoch()) != 1
                    || !approvals.permitted(id, KIND, null, null, null, null)
                    || !java.util.Objects.equals(policy, approvals.feature(id).policySha256())) {
                throw new IllegalStateException("Vision request lease or approval changed");
            }
            if (worker.task(id, KIND) == null) {
                worker.addTask(id, KIND, 0);
            }
            jdbc.update("""
                    INSERT INTO production_vision_task(production_request_id,input_sha256,input_json)
                    SELECT ?,?,? WHERE NOT EXISTS (
                        SELECT 1 FROM production_vision_task WHERE production_request_id=? AND input_sha256=?)
                    """, id, input.hash(), input.json(), id, input.hash());
            String result = jdbc.queryForObject("""
                    SELECT result_json FROM production_vision_task WHERE production_request_id=? AND input_sha256=?
                    """, String.class, id, input.hash());
            if (result == null) {
                return null;
            }
            var verdict = json.readValue(result, Result.class);
            if (!valid(request, input.hash(), verdict)) {
                throw new IllegalStateException("Stored Vision verdict failed input validation");
            }
            Integer score = null;
            if (request.expertPrompts() != null && ExpertPrompts.scoredV8(request.expertPrompts().version())) {
                score = jdbc.query("""
                        SELECT CAST(JSON_VALUE(a.details_json, '$.score') AS SIGNED)
                        FROM audit_event a JOIN production_vision_task t
                          ON t.id = JSON_VALUE(a.details_json, '$.job') AND t.production_request_id = ?
                        WHERE t.input_sha256 = ? AND a.entity_type = 'production_request' AND a.entity_id = ?
                          AND a.action = 'V8_WORKER_QUALITY_RECORDED' AND a.actor_type = 'SYSTEM'
                          AND BINARY JSON_VALUE(a.details_json, '$.subjectSha256') = BINARY t.input_sha256
                          AND BINARY JSON_VALUE(a.details_json, '$.resultSha256') = BINARY SHA2(t.result_json, 256)
                        ORDER BY a.id LIMIT 1
                        """, (rs, n) -> rs.getObject(1, Integer.class), id, input.hash(), Long.toString(id))
                        .stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
            }
            return new Review(request, verdict, score);
        });
    }

    List<Long> claimable() {
        return jdbc.queryForList("""
                SELECT v.id FROM production_vision_task v
                JOIN request_automation_grant g ON g.production_request_id=v.production_request_id
                JOIN production_request r ON r.id=v.production_request_id
                JOIN production_step s ON s.production_request_id=r.id AND s.stage=JSON_VALUE(v.input_json,'$.stage')
                WHERE g.mode='REAL' AND g.state='ACTIVE' AND r.status='RUNNING' AND r.cancel_requested_at IS NULL
                    AND (r.lease_until IS NULL OR r.lease_until<=UTC_TIMESTAMP(6))
                    AND s.status='RETRY_WAIT' AND s.last_error_code=? AND v.result_json IS NULL
                    AND v.id=(SELECT MAX(v2.id) FROM production_vision_task v2
                              WHERE v2.production_request_id=r.id AND JSON_VALUE(v2.input_json,'$.stage')=s.stage)
                ORDER BY v.id LIMIT 20
                """, Long.class, PENDING);
    }

    Task read(long id) {
        return jdbc.query("""
                SELECT id,production_request_id,input_sha256,input_json,result_json FROM production_vision_task WHERE id=?
                """, (rs, n) -> new Task(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5)),
                id).stream().findFirst().orElse(null);
    }

    boolean pending(long id) {
        var task = read(id);
        return task != null && eligible(task) && claimable().contains(id);
    }

    boolean eligible(Task task) {
        if (!PlanningJson.matches(task.input(), task.sha256())) {
            return false;
        }
        var input = json.readValue(task.input(), Input.class);
        return java.util.Objects.equals(inputModel(), input.model())
                && java.util.Objects.equals(approvals.feature(task.requestId()).policySha256(), input.evidence().get("executionPolicySha256"));
    }

    boolean adopt(Task task, String raw) throws IOException {
        var request = json.readValue(task.input(), Input.class);
        if (!eligible(task)) {
            return false;
        }
        attachments(directory(task.requestId(), task.sha256()), request.attachments());
        var result = json.rebuild().enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()
                .readValue(raw, Result.class);
        if (!valid(request, task.sha256(), result)) {
            return false;
        }
        if (jdbc.update("UPDATE production_vision_task SET result_json=? WHERE id=? AND result_json IS NULL",
                PlanningJson.encode(result).json(), task.id()) != 1) {
            return false;
        }
        if (jdbc.update("""
                UPDATE production_step SET last_error_code=NULL, retry_at=NULL, attempts=GREATEST(attempts-1,0)
                WHERE production_request_id=? AND stage=? AND status='RETRY_WAIT' AND last_error_code=?
                """, task.requestId(), request.stage(), PENDING) != 1) {
            throw new IllegalStateException("The stage is no longer waiting for this Vision result");
        }
        return true;
    }

    public static boolean valid(Input request, String sha256, Result result) {
        if (!SCHEMA.equals(result.schema()) || !sha256.equals(result.inputSha256()) || result.reason() == null
                || result.reason().isBlank() || result.reason().length() > 1200 || result.checks() == null
                || !result.checks().keySet().equals(java.util.Set.copyOf(request.checks()))
                || result.checks().values().stream().anyMatch(value -> value == null
                        || !List.of("PASS", "REJECT", "UNCERTAIN").contains(value))) {
            return false;
        }
        var values = result.checks().values();
        String expected = values.contains("REJECT") ? "REJECT" : values.contains("UNCERTAIN") ? "UNCERTAIN" : "PASS";
        return expected.equals(result.verdict());
    }

    private Path directory(long requestId, String digest) {
        return exchange.resolve("visionAssets").resolve(requestId + "-" + digest);
    }

    /** Re-check all image bytes immediately before executing or adopting; no paths from model output are used. */
    public static List<Path> attachments(Path directory, List<Attachment> manifest) throws IOException {
        Path root = directory.toAbsolutePath().normalize();
        if (!root.equals(root.toRealPath()) || manifest.isEmpty() || manifest.size() > MAX_IMAGES) {
            throw new IOException("Invalid Vision attachment directory");
        }
        var paths = new java.util.ArrayList<Path>();
        for (Attachment entry : manifest) {
            if (!entry.file().matches("image-[0-9]{2}\\.(png|jpg)")) {
                throw new IOException("Invalid Vision attachment name");
            }
            Path file = root.resolve(entry.file());
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_FILE
                    || !entry.sha256().equals(LocalWorkerProtocol.sha256(Files.readAllBytes(file)))) {
                throw new IOException("Vision attachment differs from manifest");
            }
            paths.add(file);
        }
        return List.copyOf(paths);
    }
}
