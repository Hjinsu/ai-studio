package com.aistudio.production.localworker;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.aistudio.audit.AuditService;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.media.storage.MediaProfileMapper;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.BudgetControlLock;
import com.aistudio.shared.db.LockRetryingTransactions;

import tools.jackson.databind.json.JsonMapper;

/** Owns the durable S/X (control) then X (request) approval boundary. */
@Service
public class RealWorkerApprovals {
    public enum Level { OFF, L1, L2 }

    /** @param engines the AIs a person approved; NULL in the database is the V25 approval of both */
    public record Feature(Level level, int version, String policySha256, Instant expiresAt, boolean active,
            List<String> engines) {}

    /** @param engines the stored approval list, null for a V25 approval */
    private record Policy(Feature feature, String readinessSha256, String engines) {}

    record Scope(Level level, int version, int featureVersion, String profileSha, String policySha,
            String task, Instant expiry, Long singleJob, Integer attempt, Long epoch) {}

    private static final Set<String> TASKS = Set.of("DISCOVER", "RESEARCH", "SCRIPT", "SCENES", "EDIT");
    private final JdbcTemplate jdbc;
    private final BudgetControlLock control;
    private final LockRetryingTransactions transactions;
    private final LocalWorkerMapper mapper;
    private final MediaProfileMapper profiles;
    private final AuditService audit;
    private final JsonMapper json;
    private final BooleanSupplier environmentReady;
    private final java.util.function.Predicate<String> engineReady;
    private java.util.function.Supplier<RealCliGate.Report> automaticBoot;
    private boolean automaticV8Policy;
    private static final java.util.regex.Pattern MODEL = java.util.regex.Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._-]{0,95}");
    private String visionModel = "";
    private String claudeVisionModel = "";
    private String claudeVisionEvidence = "";
    private java.nio.file.Path readinessDocument;

    @Autowired
    RealWorkerApprovals(JdbcTemplate jdbc, BudgetControlLock control, LockRetryingTransactions transactions,
            LocalWorkerMapper mapper, MediaProfileMapper profiles, AuditService audit, JsonMapper json,
            OperatingWorkerApproval operating, Environment config) {
        this(jdbc, control, transactions, mapper, profiles, audit, json, () ->
                RealCliGate.evaluate(RealCliFacts.read(jdbc, config, operating.confirmedLocked())).allowed(),
                engine -> RealCliGate.evaluate(RealCliFacts.read(jdbc, config, operating.confirmedLocked()))
                        .engineReady(engine));
        if (config.getProperty("ai-studio.local-worker.enabled", Boolean.class, false)
                && "REAL".equals(config.getProperty("ai-studio.local-worker.mode"))) {
            withVisionModel(config.getProperty("ai-studio.local-worker.vision-model", ""));
            withClaudeVision(config.getProperty("ai-studio.local-worker.claude-vision-model", ""),
                    config.getProperty("ai-studio.local-worker.claude-vision-evidence-sha256", ""));
        }
        withReadinessDocument(config.getProperty("ai-studio.local-worker.readiness-evidence-path", ""));
        automaticV8Policy = config.getProperty("ai-studio.production.worker.v8-prompts", Boolean.class, false)
                && config.getProperty("ai-studio.local-worker.v8-automatic-boot-check", Boolean.class, false);
        if (config.getProperty("ai-studio.local-worker.v8-automatic-boot-check", Boolean.class, false)) {
            automaticBoot = () -> RealCliGate.evaluate(
                    RealCliFacts.read(jdbc, config, operating.automaticallyVerifiedLocked()));
        }
    }

    RealWorkerApprovals(JdbcTemplate jdbc, BudgetControlLock control, LockRetryingTransactions transactions,
            LocalWorkerMapper mapper, MediaProfileMapper profiles, AuditService audit, JsonMapper json,
            BooleanSupplier environmentReady) {
        this(jdbc, control, transactions, mapper, profiles, audit, json, environmentReady,
                engine -> environmentReady.getAsBoolean());
    }

    RealWorkerApprovals(JdbcTemplate jdbc, BudgetControlLock control, LockRetryingTransactions transactions,
            LocalWorkerMapper mapper, MediaProfileMapper profiles, AuditService audit, JsonMapper json,
            BooleanSupplier environmentReady, java.util.function.Predicate<String> engineReady) {
        this.engineReady = engineReady;
        this.jdbc = jdbc;
        this.control = control;
        this.transactions = transactions;
        this.mapper = mapper;
        this.profiles = profiles;
        this.audit = audit;
        this.json = json;
        this.environmentReady = environmentReady;
    }

    RealWorkerApprovals withAutomaticPolicy(java.util.function.Supplier<RealCliGate.Report> evidence) {
        automaticV8Policy = true;
        automaticBoot = evidence;
        return this;
    }

    RealWorkerApprovals withVisionModel(String approvedModel) {
        this.visionModel = approvedModel;
        return this;
    }

    /**
     * Claude reviews Vision only with a pinned model and the SHA-256 of the evidence document of its real CLI trial
     * (2026-12-08, Read tool in the attachment-only working directory). Both become part of the approved policy.
     */
    RealWorkerApprovals withClaudeVision(String model, String evidenceSha256) {
        this.claudeVisionModel = model == null ? "" : model;
        this.claudeVisionEvidence = evidenceSha256 == null ? "" : evidenceSha256;
        return this;
    }

    /**
     * The readiness evidence document whose SHA-256 the maintenance connection registered. When set, the server hashes
     * it itself so nobody types the hash, and refuses L1/L2 while the document differs from what was registered.
     */
    RealWorkerApprovals withReadinessDocument(String path) {
        this.readinessDocument = path == null || path.isBlank() ? null : java.nio.file.Path.of(path.trim());
        return this;
    }

    /** UNCONFIGURED: no document path; MISSING: the document cannot be read; else the registered value compared. */
    public enum EvidenceState { UNCONFIGURED, UNREGISTERED, MISSING, MATCHES, CHANGED }

    private record Evidence(EvidenceState state, String documentSha256) {}

    private Evidence evidence(String registered) {
        if (readinessDocument == null) {
            return new Evidence(registered == null ? EvidenceState.UNREGISTERED : EvidenceState.UNCONFIGURED, null);
        }
        String sha;
        try {
            sha = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(java.nio.file.Files.readAllBytes(readinessDocument)));
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException e) {
            return new Evidence(EvidenceState.MISSING, null);
        }
        if (registered == null) {
            return new Evidence(EvidenceState.UNREGISTERED, sha);
        }
        return new Evidence(sha.equals(registered) ? EvidenceState.MATCHES : EvidenceState.CHANGED, sha);
    }

    /** The model an AI reviews Vision with, or null when that AI may not review Vision. */
    String visionModel(String engine) {
        if (AiEngines.CODEX.equals(engine)) {
            return MODEL.matcher(visionModel).matches() ? visionModel : null;
        }
        return AiEngines.CLAUDE.equals(engine) && MODEL.matcher(claudeVisionModel).matches()
                && claudeVisionEvidence.matches("[0-9a-f]{64}") ? claudeVisionModel : null;
    }

    String visionModel(long requestId, String engine) {
        return AiEngines.CLAUDE.equals(engine) && com.aistudio.production.content.ExpertPrompts.VERSION_8.equals(expertVersion(requestId)) ? null : visionModel(engine);
    }

    Feature feature(long requestId) {
        var policy = readPolicy();
        return automaticRequest(requestId) ? automaticFeature(policy) : policy.feature();
    }

    public Feature feature() {
        return readPolicy().feature();
    }

    /** One AI as the policy screen shows it: ready now (subscription check and pinned CLI) and its Vision model. */
    public record EngineState(String engine, boolean ready, String visionModel) {}

    /**
     * The policy with what a person needs to decide on it: the registered readiness SHA-256, the environment and each
     * AI's readiness, and whether this L1 version's trial is granted and completed (the L2 precondition). Read only.
     */
    public record Overview(Level level, int version, String policySha256, Instant expiresAt, boolean active,
            List<String> engines, String readinessSha256, EvidenceState evidenceState, String documentSha256,
            boolean environmentReady, List<EngineState> engineStates, boolean trialGranted, boolean trialCompleted) {}

    public Overview overview() {
        return transactions.execute(() -> {
            control.shared();
            var policy = readPolicy();
            var f = policy.feature();
            boolean l1 = f.level() == Level.L1 && f.policySha256() != null;
            boolean granted = l1 && Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM request_automation_grant
                        WHERE mode = 'REAL' AND execution_level = 'L1' AND feature_version = ?)
                    """, Boolean.class, f.version()));
            boolean completed = l1 && Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM request_automation_grant
                        WHERE mode = 'REAL' AND execution_level = 'L1' AND policy_sha256 = ?
                          AND feature_version = ? AND state = 'COMPLETED' AND verified_at IS NOT NULL)
                    """, Boolean.class, f.policySha256(), f.version()));
            var engines = List.of(AiEngines.CLAUDE, AiEngines.CODEX).stream()
                    .map(e -> new EngineState(e, engineReady.test(e), visionModel(e))).toList();
            var evidence = evidence(policy.readinessSha256());
            return new Overview(f.level(), f.version(), f.policySha256(), f.expiresAt(), f.active(), f.engines(),
                    policy.readinessSha256(), evidence.state(), evidence.documentSha256(), environmentReady.getAsBoolean(), engines, granted, completed);
        });
    }

    /** This request's REAL grant as stored: L1 single trial or L2 production, its task, state and verification. */
    public record GrantView(Level level, String task, String state, int featureVersion, Instant expiresAt,
            boolean verified) {}

    /**
     * What the request screen needs to offer an L1 single trial: the policy, the request's current Worker step, whether
     * it is a live REAL request, and its grant. Read only; the trial itself is still judged by {@link #grantL1}.
     */
    public record RequestView(Level policyLevel, int policyVersion, Instant policyExpiresAt, boolean policyActive,
            String currentTask, boolean realProfile, GrantView grant) {}

    public RequestView requestView(long requestId) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM production_request WHERE id = ?)",
                Boolean.class, requestId))) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        var f = feature(requestId);
        String current = mapper.editWaiting(requestId) ? "EDIT" : jdbc.query("""
                SELECT stage FROM production_step WHERE production_request_id = ? AND status <> 'SUCCEEDED'
                ORDER BY id LIMIT 1
                """, (rs, n) -> rs.getString(1), requestId).stream().findFirst().orElse(null);
        var grant = jdbc.query("""
                SELECT execution_level, authorized_task, state, feature_version, expires_at, verified_at IS NOT NULL
                FROM request_automation_grant WHERE production_request_id = ? AND mode = 'REAL'
                """, (rs, n) -> new GrantView(Level.valueOf(rs.getString(1)), rs.getString(2), rs.getString(3),
                        rs.getInt(4), instant(rs.getTimestamp(5)), rs.getBoolean(6)), requestId)
                .stream().findFirst().orElse(null);
        return new RequestView(f.level(), f.version(), f.expiresAt(), f.active(), current, liveRealProfile(requestId),
                grant);
    }

    private Policy readPolicy() {
        return jdbc.queryForObject("""
                SELECT execution_level, version, policy_sha256, expires_at, readiness_sha256,
                       COALESCE(expires_at > UTC_TIMESTAMP(6), FALSE) AS live, engines
                FROM worker_automation_feature WHERE id = 1
                """, (rs, n) -> new Policy(new Feature(Level.valueOf(rs.getString(1)), rs.getInt(2),
                        rs.getString(3), instant(rs.getTimestamp(4)), rs.getBoolean(6), engines(rs.getString(7))),
                        rs.getString(5), rs.getString(7)));
    }

    public Feature setFeature(Actor actor, int version, Level level, String readinessSha256, Instant expires) {
        return setFeature(actor, version, level, readinessSha256, expires, null);
    }

    /**
     * @param engines the AIs approved for REAL runs; null approves both as before V28. Every approved AI must be ready
     *        now; an AI that is not approved never runs.
     */
    public Feature setFeature(Actor actor, int version, Level level, String readinessSha256, Instant expires,
            List<String> engines) {
        requireAdmin(actor);
        String stored = engines == null ? null : storedEngines(engines);
        return transactions.execute(() -> {
            control.exclusive();
            var policy = readPolicy();
            var current = policy.feature();
            if (current.version() != version) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            if (level != Level.OFF && (readinessSha256 == null || !readinessSha256.equals(policy.readinessSha256())
                    || !environmentReady.getAsBoolean() || !future(expires)
                    || !engines(stored).stream().allMatch(engineReady))) {
                throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET);
            }
            if (level != Level.OFF && readinessDocument != null
                    && evidence(policy.readinessSha256()).state() != EvidenceState.MATCHES) {
                throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET,
                        "The readiness document differs from the registered evidence.");
            }
            String hash = level == Level.OFF ? null : policyHash(readinessSha256, stored);
            if (level != Level.OFF && hash.isEmpty()) {
                throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET);
            }
            if (level == Level.L2 && (current.level() != Level.L1 || !current.active()
                    || !hash.equals(current.policySha256()) || !Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM request_automation_grant
                        WHERE mode = 'REAL' AND execution_level = 'L1' AND policy_sha256 = ?
                          AND feature_version = ? AND state = 'COMPLETED' AND verified_at IS NOT NULL)
                        """, Boolean.class, hash, version)))) {
                throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "A completed L1 trial is required.");
            }
            jdbc.update("""
                    UPDATE worker_automation_feature SET execution_level = ?, policy_sha256 = ?, expires_at = ?,
                        approved_by = ?, engines = ?, version = version + 1, updated_at = UTC_TIMESTAMP(6) WHERE id = 1
                    """, level.name(), hash, level == Level.OFF ? null : Timestamp.from(expires), actor.userId(),
                    stored);
            jdbc.update("""
                    UPDATE request_automation_grant SET state = 'REVOKED', version = version + 1,
                        updated_at = UTC_TIMESTAMP(6)
                    WHERE mode = 'REAL' AND state IN ('ACTIVE','PAUSED')
                    """);
            audit.record(actor, "REAL_WORKER_FEATURE_CHANGED", "worker_automation_feature", 1,
                    Map.of("level", level.name(), "version", version + 1, "engines", engines(stored)));
            return feature();
        });
    }

    public void grantL1(Actor actor, long requestId, String task, int featureVersion, Instant expires) {
        requireAdmin(actor);
        if (!TASKS.contains(task)) {
            throw ApiException.validation("task", "Unsupported single trial task.");
        }
        transactions.run(() -> {
            control.exclusive();
            if (mapper.lockRequest(requestId) == null) {
                throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
            }
            var policy = readPolicy();
            var f = policy.feature();
            var previous = scope(requestId);
            if (previous != null && previous.level() == Level.L1 && previous.featureVersion() == featureVersion
                    && task.equals(previous.task()) && expires.equals(previous.expiry())
                    && f.version() == featureVersion) {
                return;
            }
            if (f.level() != Level.L1 || f.version() != featureVersion || !usable(policy)
                    || !future(expires) || expires.isAfter(f.expiresAt())
                    || previous != null || Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM request_automation_grant
                            WHERE mode = 'REAL' AND execution_level = 'L1' AND feature_version = ?)
                        """, Boolean.class, featureVersion))) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
            if (!trialTaskCurrent(requestId, task)) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The requested trial task is not current.");
            }
            insertGrant(actor, requestId, f, task, expires);
        });
    }

    private boolean trialTaskCurrent(long requestId, String task) {
        if ("EDIT".equals(task)) {
            return mapper.editWaiting(requestId);
        }
        return jdbc.query("""
                SELECT s.stage FROM production_step s JOIN production_request r ON r.id = s.production_request_id
                WHERE r.id = ? AND (r.lease_until IS NULL OR r.lease_until <= UTC_TIMESTAMP(6))
                  AND s.status <> 'SUCCEEDED' ORDER BY s.id LIMIT 1
                """, (rs, n) -> rs.getString(1), requestId).contains(task);
    }

    /** Called in the user-start transaction under control S, immediately after freezing the profile. */
    void grantUserStart(long requestId, long actorId) {
        var policy = readPolicy();
        var feature = policy.feature();
        if (automaticRequest(requestId)) {
            Feature checked = automaticFeature(policy);
            if (!checked.active()) {
                throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "V8 Worker safety checks did not pass.");
            }
            insertGrant(Actor.admin(actorId), requestId, checked, null, checked.expiresAt());
            audit.record(Actor.system(), "V8_WORKER_POLICY_CHECKED", "production_request", requestId,
                    Map.of("policySha256", checked.policySha256(), "expiresAt", checked.expiresAt().toString()));
            return;
        }
        if (feature.level() == Level.L2 && usableForRequest(policy, requestId)) {
            insertGrant(Actor.admin(actorId), requestId, feature, null, feature.expiresAt());
        }
    }

    /** A live v2-media-3 request whose frozen attempt profile is intact and REAL: the only kind a grant may name. */
    private boolean liveRealProfile(long requestId) {
        var profile = profiles.find(requestId);
        return profile != null && PlanningJson.matches(profile.json(), profile.hash())
                && "REAL".equals(json.readTree(profile.json()).path("supplierMode").asString())
                && Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM production_request WHERE id = ? AND pipeline_version = 'v2-media-3'
                        AND cancel_requested_at IS NULL AND status IN ('QUEUED','RUNNING'))
                    """, Boolean.class, requestId));
    }

    private void insertGrant(Actor actor, long requestId, Feature feature, String task, Instant expires) {
        var profile = profiles.find(requestId);
        if (!liveRealProfile(requestId)) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "A live REAL attempt profile is required.");
        }
        jdbc.update("""
                INSERT INTO request_automation_grant(production_request_id, mode, state, started_by, execution_level,
                    feature_version, profile_sha256, policy_sha256, authorized_task, expires_at, engine_mode)
                VALUES (?, 'REAL', 'ACTIVE', ?, ?, ?, ?, ?, ?, ?, (SELECT default_mode FROM ai_engine_setting WHERE id = 1))
                """, requestId, actor.userId(), feature.level().name(), feature.version(), profile.hash(),
                feature.policySha256(), task, Timestamp.from(expires));
        var expert = com.aistudio.production.content.ExpertPrompts.fromProfile(profile.json(), profile.hash(), json);
        boolean v8 = expert != null
                && com.aistudio.production.content.ExpertPrompts.v8(expert.version());
        for (String stage : task == null ? TASKS : List.of(task)) {
            // Existing recovery counts completed failures and quarantines unconfirmed executions separately.
            mapper.addTask(requestId, stage, v8 && LocalWorkerHub.FILE_STAGES.stream()
                    .anyMatch(fileStage -> fileStage.name().equals(stage)) ? 1 : 0);
        }
        audit.record(actor, "REAL_WORKER_REQUEST_GRANTED", "production_request", requestId,
                Map.of("level", feature.level().name(), "scope", task == null ? "PRODUCTION" : task,
                        "featureVersion", feature.version(), "expiresAt", expires.toString()));
    }

    public void revoke(Actor actor, long requestId) {
        requireAdmin(actor);
        transactions.run(() -> {
            control.shared();
            mapper.lockRequest(requestId);
            if (jdbc.update("""
                    UPDATE request_automation_grant SET state = 'REVOKED', version = version + 1,
                        updated_at = UTC_TIMESTAMP(6)
                    WHERE production_request_id = ? AND mode = 'REAL' AND state IN ('ACTIVE','PAUSED')
                    """, requestId) == 1) {
                audit.record(actor, "REAL_WORKER_REQUEST_REVOKED", "production_request", requestId, Map.of());
            }
        });
    }

    boolean ready() {
        return transactions.execute(() -> {
            control.shared();
            var policy = readPolicy();
            return usable(policy) || automaticReady(policy) || automaticV8Policy && automaticFeature(policy).active();
        });
    }

    private static final String CONTRACT_TRANSITION = "V8_WORKER_STAGE_CONTRACT_TRANSITION";

    void recordContractRetry(long requestId, long stepId, long jobId, int attempt, long epoch) {
        var profile = profiles.find(requestId);
        if (profile == null || !com.aistudio.production.content.ExpertPrompts.VERSION_8.equals(expertVersion(requestId))
                || retryContract(requestId, stepId, attempt + 1) != null) {
            return;
        }
        audit.record(Actor.system(), CONTRACT_TRANSITION, "production_request", requestId, Map.of(
                "stepId", stepId, "job", jobId, "attempt", attempt, "epoch", epoch, "profileSha256", profile.hash(),
                "from", com.aistudio.production.content.ExpertPrompts.VERSION_8,
                "to", com.aistudio.production.content.ExpertPrompts.VERSION_8_1));
    }

    com.aistudio.production.content.ExpertPrompts.Selection retryContract(long requestId, long stepId, int nextAttempt) {
        if (nextAttempt < 2 || !com.aistudio.production.content.ExpertPrompts.VERSION_8.equals(expertVersion(requestId))) {
            return null;
        }
        var profile = profiles.find(requestId);
        String version = com.aistudio.production.content.ExpertPrompts.VERSION_8_1;
        boolean recorded = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM audit_event WHERE action = ? AND actor_type = 'SYSTEM'
                   AND outcome = 'SUCCESS' AND entity_type = 'production_request' AND entity_id = ?
                   AND JSON_VALUE(details_json, '$.stepId') = ?
                   AND CAST(JSON_VALUE(details_json, '$.attempt') AS UNSIGNED) < ?
                   AND JSON_VALUE(details_json, '$.profileSha256') = ?
                   AND JSON_VALUE(details_json, '$.to') = ?)
                """, Boolean.class, CONTRACT_TRANSITION, Long.toString(requestId), stepId, nextAttempt, profile.hash(), version));
        return recorded ? com.aistudio.production.content.ExpertPrompts.forVersion(version) : null;
    }

    boolean scoredRequest(long requestId) {
        return com.aistudio.production.content.ExpertPrompts.VERSION_8_1.equals(expertVersion(requestId));
    }

    PlanningCandidates planningCandidates() {
        return new PlanningCandidates(jdbc);
    }

    void recordQuality(long requestId, Map<String, ?> details) {
        audit.record(Actor.system(), "V8_WORKER_QUALITY_RECORDED", "production_request", requestId, details);
    }

    private boolean automaticRequest(long requestId) {
        return automaticV8Policy && scoredRequest(requestId);
    }

    /** Request-scoped policy. The global level and existing grants are left intact. */
    private Feature automaticFeature(Policy policy) {
        String evidenceHash = policy.readinessSha256();
        var engines = List.of(AiEngines.CLAUDE, AiEngines.CODEX);
        if (automaticBoot == null || evidenceHash == null || evidence(evidenceHash).state() != EvidenceState.MATCHES) {
            return new Feature(Level.OFF, policy.feature().version(), null, null, false, engines);
        }
        String environmentPolicy = policyHash(evidenceHash, storedEngines(engines));
        var expiry = jdbc.query("""
                SELECT r.expires_at FROM operating_pc_registration r JOIN app_installation i
                    ON i.id = 1 AND i.installation_id = r.installation_id
                WHERE r.revoked_at IS NULL AND r.expires_at > UTC_TIMESTAMP(6)
                  AND r.environment_sha256 IS NOT NULL AND i.environment = 'PRODUCTION'
                """, (rs, n) -> instant(rs.getTimestamp(1))).stream().findFirst().orElse(null);
        boolean active = !environmentPolicy.isEmpty() && expiry != null && automaticBoot.get().allowed();
        String hash = environmentPolicy.isEmpty() ? null : CanonicalJson.sha256(Map.of(
                "contract", "v8-automatic-worker-policy-1", "environmentPolicy", environmentPolicy,
                "featureVersion", policy.feature().version()));
        return new Feature(Level.L2, policy.feature().version(), hash, expiry, active, engines);
    }

    private boolean usableForRequest(Policy policy, long requestId) {
        return usable(policy) || (automaticBoot != null && isV8(requestId) && automaticReady(policy));
    }

    private boolean automaticReady(Policy policy) {
        return automaticBoot != null && policy.feature().level() == Level.L2 && validPolicy(policy)
                && evidence(policy.readinessSha256()).state() == EvidenceState.MATCHES
                && policy.feature().engines().stream().anyMatch(automaticBoot.get()::engineReady);
    }

    private boolean isV8(long requestId) {
        return com.aistudio.production.content.ExpertPrompts.v8(expertVersion(requestId));
    }

    private String expertVersion(long requestId) {
        var profile = profiles.find(requestId);
        var expert = profile == null ? null
                : com.aistudio.production.content.ExpertPrompts.fromProfile(profile.json(), profile.hash(), json);
        return expert == null ? "" : expert.version();
    }

    private boolean usable(Policy policy) {
        return validPolicy(policy) && environmentReady.getAsBoolean();
    }

    private boolean validPolicy(Policy policy) {
        return policy.feature().level() != Level.OFF && policy.feature().active()
                && policy.readinessSha256() != null
                && policyHash(policy.readinessSha256(), policy.engines())
                        .equals(policy.feature().policySha256());
    }

    /** Whether REAL runs may use this AI now: approved by a person and ready on its own. Caller holds control S/X. */
    boolean engineUsable(String engine) {
        return readPolicy().feature().engines().contains(engine) && engineReady.test(engine);
    }

    boolean engineUsable(long requestId, String engine) {
        if (automaticRequest(requestId)) {
            var checked = automaticFeature(readPolicy());
            return checked.active() && checked.engines().contains(engine) && automaticBoot.get().engineReady(engine);
        }
        if (engineUsable(engine)) {
            return true;
        }
        var policy = readPolicy();
        return automaticBoot != null && isV8(requestId) && policy.feature().level() == Level.L2
                && policy.feature().engines().contains(engine) && validPolicy(policy)
                && evidence(policy.readinessSha256()).state() == EvidenceState.MATCHES
                && automaticBoot.get().engineReady(engine);
    }

    /** Both AIs when no list was stored (the V25 approval), otherwise the stored list. */
    private static List<String> engines(String stored) {
        return stored == null ? List.of(AiEngines.CLAUDE, AiEngines.CODEX) : List.of(stored.split(","));
    }

    private static String storedEngines(List<String> engines) {
        var sorted = engines.stream().distinct().sorted().toList();
        if (sorted.isEmpty() || !List.of(AiEngines.CLAUDE, AiEngines.CODEX).containsAll(sorted)) {
            throw ApiException.validation("engines", "must name CLAUDE, CODEX or both");
        }
        return String.join(",", sorted);
    }

    private String policyHash(String evidence, String engines) {
        var registration = jdbc.query("""
                SELECT r.id FROM operating_pc_registration r JOIN app_installation i
                    ON i.id = 1 AND i.installation_id = r.installation_id
                WHERE r.revoked_at IS NULL AND r.expires_at > UTC_TIMESTAMP(6)
                  AND r.environment_sha256 IS NOT NULL AND i.environment = 'PRODUCTION'
                """, (rs, n) -> rs.getLong(1));
        if (registration.size() != 1) {
            return "";
        }
        var claims = new java.util.LinkedHashMap<String, Object>(Map.of("ready", evidence, "registration", registration.getFirst(),
                "policyVersion", 1, "tasks", TASKS.stream().sorted().toList(), "roles", List.of("CLAUDE", "CODEX")));
        if (engines != null) {
            // V28: the approved AIs are part of what a person approved; V25 approvals keep their hash.
            claims.put("engines", List.of(engines.split(",")));
        }
        if (!visionModel.isBlank()) {
            claims.put("visionModel", visionModel);
            claims.put("visionScope", "L2-CODEX");
        }
        if (visionModel(AiEngines.CLAUDE) != null) {
            // Claude Vision approval; without it the approved policy keeps its earlier hash
            claims.put("claudeVisionModel", claudeVisionModel);
            claims.put("claudeVisionEvidence", claudeVisionEvidence);
            claims.put("claudeVisionScope", "L2-CLAUDE-READ");
        }
        return CanonicalJson.sha256(claims);
    }

    Scope scope(long requestId) {
        return jdbc.query("""
                SELECT execution_level, version, feature_version, profile_sha256, policy_sha256, authorized_task,
                    expires_at, single_job_id, single_attempt, single_epoch
                FROM request_automation_grant WHERE production_request_id = ? AND mode = 'REAL'
                """, (rs, n) -> new Scope(Level.valueOf(rs.getString(1)), rs.getInt(2), rs.getInt(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), instant(rs.getTimestamp(7)),
                        rs.getObject(8, Long.class), rs.getObject(9, Integer.class), rs.getObject(10, Long.class)),
                requestId).stream().findFirst().orElse(null);
    }

    /** Caller holds control S/X and the request lock. */
    boolean permitted(long requestId, String task, Integer version, Long job, Integer attempt, Long epoch) {
        var grant = mapper.read(requestId);
        var scope = scope(requestId);
        var policy = readPolicy();
        boolean automatic = automaticRequest(requestId);
        var feature = automatic ? automaticFeature(policy) : policy.feature();
        if (grant == null || !"ACTIVE".equals(grant.state()) || scope == null
                || (version != null && scope.version() != version) || !future(scope.expiry())
                || scope.featureVersion() != feature.version() || scope.level() != feature.level()
                || !scope.policySha().equals(feature.policySha256())
                || (scope.level() == Level.L1 && (!task.equals(scope.task())
                    || (scope.singleJob() != null && !(scope.singleJob().equals(job)
                        && scope.attempt().equals(attempt) && scope.epoch().equals(epoch)))))
                || (VisionTasks.KIND.equals(task) && (scope.level() != Level.L2
                        || visionModel.isBlank() && visionModel(AiEngines.CLAUDE) == null))
                || (scope.level() == Level.L2 && !TASKS.contains(task) && !"SELECT".equals(task)
                        && !VisionTasks.KIND.equals(task))) {
            return false;
        }
        var profile = profiles.find(requestId);
        return profile != null && scope.profileSha().equals(profile.hash()) && (automatic ? feature.active() : usableForRequest(policy, requestId));
    }

    boolean bindSingle(long requestId, int version, long job, int attempt, long epoch) {
        var scope = scope(requestId);
        return scope.level() != Level.L1 || scope.singleJob() != null || jdbc.update("""
                UPDATE request_automation_grant SET single_job_id = ?, single_attempt = ?, single_epoch = ?
                WHERE production_request_id = ? AND mode = 'REAL' AND state = 'ACTIVE'
                  AND version = ? AND single_job_id IS NULL
                """, job, attempt, epoch, requestId, version) == 1;
    }

    void completeSingle(long requestId, int version, String task) {
        boolean verified = "EDIT".equals(task) || Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM production_step
                    WHERE production_request_id = ? AND stage = ? AND status = 'SUCCEEDED')
                """, Boolean.class, requestId, task));
        int completed = jdbc.update("""
                UPDATE request_automation_grant SET state = 'COMPLETED', verified_at = IF(?, UTC_TIMESTAMP(6), NULL),
                    version = version + 1, updated_at = UTC_TIMESTAMP(6)
                WHERE production_request_id = ? AND mode = 'REAL' AND execution_level = 'L1'
                  AND state = 'ACTIVE' AND version = ? AND single_job_id IS NOT NULL
                """, verified, requestId, version);
        audit.record(Actor.system(), "REAL_WORKER_RESULT_ADOPTED", "production_request", requestId,
                Map.of("task", task, "approvalVersion", version, "singleTrial", completed == 1,
                        "verified", verified));
    }

    /** @param engine the AI the slot starts on; null when the start was denied */
    void auditRun(long requestId, String task, String role, String engine, boolean allowed) {
        var details = new java.util.LinkedHashMap<String, Object>(Map.of("task", task, "role", role));
        if (engine != null) {
            details.put("engine", engine);
            if (VisionTasks.KIND.equals(task) && visionModel(engine) != null) {
                details.put("model", visionModel(engine));
            }
        }
        audit.record(Actor.system(), allowed ? "REAL_WORKER_RUN_AUTHORIZED" : "REAL_WORKER_RUN_DENIED",
                allowed ? AuditService.Outcome.SUCCESS : AuditService.Outcome.DENIED, "production_request", requestId,
                null, details);
    }

    private boolean future(Instant instant) {
        return instant != null && Boolean.TRUE.equals(jdbc.queryForObject("SELECT ? > UTC_TIMESTAMP(6)",
                Boolean.class, Timestamp.from(instant)));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static void requireAdmin(Actor actor) {
        if (actor == null || actor.type() != AuditService.ActorType.ADMIN || actor.userId() == null) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
    }
}
