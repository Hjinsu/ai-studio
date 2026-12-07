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

    public record Feature(Level level, int version, String policySha256, Instant expiresAt, boolean active) {}

    private record Policy(Feature feature, String readinessSha256) {}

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
    private String visionModel = "";

    @Autowired
    RealWorkerApprovals(JdbcTemplate jdbc, BudgetControlLock control, LockRetryingTransactions transactions,
            LocalWorkerMapper mapper, MediaProfileMapper profiles, AuditService audit, JsonMapper json,
            OperatingWorkerApproval operating, Environment config) {
        this(jdbc, control, transactions, mapper, profiles, audit, json, () ->
                RealCliGate.evaluate(RealCliFacts.read(jdbc, config, operating.confirmedLocked())).allowed());
        if (config.getProperty("ai-studio.local-worker.enabled", Boolean.class, false)
                && "REAL".equals(config.getProperty("ai-studio.local-worker.mode"))) {
            withVisionModel(config.getProperty("ai-studio.local-worker.vision-model", ""));
        }
    }

    RealWorkerApprovals(JdbcTemplate jdbc, BudgetControlLock control, LockRetryingTransactions transactions,
            LocalWorkerMapper mapper, MediaProfileMapper profiles, AuditService audit, JsonMapper json,
            BooleanSupplier environmentReady) {
        this.jdbc = jdbc;
        this.control = control;
        this.transactions = transactions;
        this.mapper = mapper;
        this.profiles = profiles;
        this.audit = audit;
        this.json = json;
        this.environmentReady = environmentReady;
    }

    RealWorkerApprovals withVisionModel(String approvedModel) {
        this.visionModel = approvedModel;
        return this;
    }

    public Feature feature() {
        return readPolicy().feature();
    }

    private Policy readPolicy() {
        return jdbc.queryForObject("""
                SELECT execution_level, version, policy_sha256, expires_at, readiness_sha256,
                       COALESCE(expires_at > UTC_TIMESTAMP(6), FALSE) AS live
                FROM worker_automation_feature WHERE id = 1
                """, (rs, n) -> new Policy(new Feature(Level.valueOf(rs.getString(1)), rs.getInt(2),
                        rs.getString(3), instant(rs.getTimestamp(4)), rs.getBoolean(6)), rs.getString(5)));
    }

    public Feature setFeature(Actor actor, int version, Level level, String readinessSha256, Instant expires) {
        requireAdmin(actor);
        return transactions.execute(() -> {
            control.exclusive();
            var policy = readPolicy();
            var current = policy.feature();
            if (current.version() != version) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            if (level != Level.OFF && (readinessSha256 == null || !readinessSha256.equals(policy.readinessSha256())
                    || !environmentReady.getAsBoolean() || !future(expires))) {
                throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET);
            }
            String hash = level == Level.OFF ? null : policyHash(readinessSha256);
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
                        approved_by = ?, version = version + 1, updated_at = UTC_TIMESTAMP(6) WHERE id = 1
                    """, level.name(), hash, level == Level.OFF ? null : Timestamp.from(expires), actor.userId());
            jdbc.update("""
                    UPDATE request_automation_grant SET state = 'REVOKED', version = version + 1,
                        updated_at = UTC_TIMESTAMP(6)
                    WHERE mode = 'REAL' AND state IN ('ACTIVE','PAUSED')
                    """);
            audit.record(actor, "REAL_WORKER_FEATURE_CHANGED", "worker_automation_feature", 1,
                    Map.of("level", level.name(), "version", version + 1));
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
        if (feature.level() == Level.L2 && usable(policy)) {
            insertGrant(Actor.admin(actorId), requestId, feature, null, feature.expiresAt());
        }
    }

    private void insertGrant(Actor actor, long requestId, Feature feature, String task, Instant expires) {
        var profile = profiles.find(requestId);
        if (profile == null || !PlanningJson.matches(profile.json(), profile.hash())
                || !"REAL".equals(json.readTree(profile.json()).path("supplierMode").asString())
                || !Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM production_request WHERE id = ? AND pipeline_version = 'v2-media-3'
                        AND cancel_requested_at IS NULL AND status IN ('QUEUED','RUNNING'))
                    """, Boolean.class, requestId))) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "A live REAL attempt profile is required.");
        }
        jdbc.update("""
                INSERT INTO request_automation_grant(production_request_id, mode, state, started_by, execution_level,
                    feature_version, profile_sha256, policy_sha256, authorized_task, expires_at)
                VALUES (?, 'REAL', 'ACTIVE', ?, ?, ?, ?, ?, ?, ?)
                """, requestId, actor.userId(), feature.level().name(), feature.version(), profile.hash(),
                feature.policySha256(), task, Timestamp.from(expires));
        for (String stage : task == null ? TASKS : List.of(task)) {
            mapper.addTask(requestId, stage, 0);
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
            return usable(readPolicy());
        });
    }

    private boolean usable(Policy policy) {
        return policy.feature().level() != Level.OFF && policy.feature().active()
                && policy.readinessSha256() != null && policyHash(policy.readinessSha256()).equals(policy.feature().policySha256())
                && environmentReady.getAsBoolean();
    }

    private String policyHash(String evidence) {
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
        if (!visionModel.isBlank()) {
            claims.put("visionModel", visionModel);
            claims.put("visionScope", "L2-CODEX");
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
        var feature = policy.feature();
        if (grant == null || !"ACTIVE".equals(grant.state()) || scope == null
                || (version != null && scope.version() != version) || !future(scope.expiry())
                || scope.featureVersion() != feature.version() || scope.level() != feature.level()
                || !scope.policySha().equals(feature.policySha256())
                || (scope.level() == Level.L1 && (!task.equals(scope.task())
                    || (scope.singleJob() != null && !(scope.singleJob().equals(job)
                        && scope.attempt().equals(attempt) && scope.epoch().equals(epoch)))))
                || (VisionTasks.KIND.equals(task) && (scope.level() != Level.L2 || visionModel.isBlank()))
                || (scope.level() == Level.L2 && !TASKS.contains(task) && !"SELECT".equals(task)
                        && !VisionTasks.KIND.equals(task))) {
            return false;
        }
        var profile = profiles.find(requestId);
        return profile != null && scope.profileSha().equals(profile.hash()) && usable(policy);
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

    void auditRun(long requestId, String task, String role, boolean allowed) {
        audit.record(Actor.system(), allowed ? "REAL_WORKER_RUN_AUTHORIZED" : "REAL_WORKER_RUN_DENIED",
                allowed ? AuditService.Outcome.SUCCESS : AuditService.Outcome.DENIED, "production_request", requestId,
                null, Map.of("task", task, "role", role));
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
