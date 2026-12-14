package com.aistudio.production.localworker;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.aistudio.audit.AuditService;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.LockRetryingTransactions;

/**
 * Which AI runs a Worker slot (V2-05C engine switch, user approval 2026-12-08). The Worker keeps two slots: CLAUDE is
 * the author slot and CODEX the reviewer slot. The request's mode decides which AIs may run each slot; an AI is given
 * work only while it is available, capable of the task and, for REAL runs, approved and ready on its own.
 *
 * <p>An AI becomes unavailable only by a person's declaration or by a documented usage-limit response; any other failure
 * stays an ordinary failure. Once the declared reset time passes the AI is offered work again, and the next run shows
 * whether it really can run.
 */
@Service
public class AiEngines {
    public static final String CLAUDE = "CLAUDE";
    public static final String CODEX = "CODEX";
    /** The author slot and the reviewer slot, named by the AI that ran them before V28. */
    public static final String AUTHOR_SLOT = CLAUDE;
    public static final String REVIEW_SLOT = CODEX;

    public enum Mode { AUTO, HYBRID, CLAUDE_ONLY, CODEX_ONLY }

    public record Status(String engine, String state, String reason, String note, Instant resetAt, int version,
            boolean eligible) {}

    public record Overview(Mode defaultMode, int version, List<Status> engines) {}

    private final JdbcTemplate jdbc;
    private final LockRetryingTransactions transactions;
    private final AuditService audit;

    public AiEngines(JdbcTemplate jdbc, LockRetryingTransactions transactions, AuditService audit) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.audit = audit;
    }

    /** The AIs a mode lets run a slot, in order of preference. */
    static List<String> preference(Mode mode, String slot) {
        boolean author = AUTHOR_SLOT.equals(slot);
        return switch (mode) {
            case HYBRID -> List.of(author ? CLAUDE : CODEX);
            case CLAUDE_ONLY -> List.of(CLAUDE);
            case CODEX_ONLY -> List.of(CODEX);
            case AUTO -> author ? List.of(CLAUDE, CODEX) : List.of(CODEX, CLAUDE);
        };
    }

    /**
     * Whether an AI can do a task. Vision needs an AI whose image input was verified and approved: Codex with
     * {@code --image} (2026-12-07), Claude with the Read tool in an attachment-only directory (2026-12-08 trial), each
     * only with its own approved Vision model ({@code vision}).
     */
    static boolean capable(String engine, String kind, Predicate<String> vision) {
        return !VisionTasks.KIND.equals(kind) || vision.test(engine);
    }

    /** Before Claude Vision is approved: only Codex reviews Vision. */
    static boolean capable(String engine, String kind) {
        return capable(engine, kind, CODEX::equals);
    }

    /** The AI to run a slot now, or null when none may: the request then waits until one is restored. */
    static String choose(Mode mode, String slot, String kind, Predicate<String> usable) {
        return choose(mode, slot, kind, usable, CODEX::equals);
    }

    static String choose(Mode mode, String slot, String kind, Predicate<String> usable, Predicate<String> vision) {
        for (String engine : preference(mode, slot)) {
            if (capable(engine, kind, vision) && usable.test(engine)) {
                return engine;
            }
        }
        return null;
    }

    /** Available now: never declared unavailable, restored, or past its declared reset time. */
    public List<String> eligible() {
        return jdbc.queryForList("""
                SELECT engine FROM ai_engine_status
                WHERE state = 'AVAILABLE' OR (reset_at IS NOT NULL AND reset_at <= UTC_TIMESTAMP(6))
                ORDER BY engine
                """, String.class);
    }

    public Mode defaultMode() {
        return Mode.valueOf(jdbc.queryForObject("SELECT default_mode FROM ai_engine_setting WHERE id = 1",
                String.class));
    }

    public Overview overview() {
        var setting = jdbc.queryForMap("SELECT default_mode, version FROM ai_engine_setting WHERE id = 1");
        var engines = jdbc.query("""
                SELECT engine, state, reason, note, reset_at, version,
                       state = 'AVAILABLE' OR (reset_at IS NOT NULL AND reset_at <= UTC_TIMESTAMP(6)) AS eligible
                FROM ai_engine_status ORDER BY engine
                """, (rs, n) -> new Status(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        instant(rs.getTimestamp(5)), rs.getInt(6), rs.getBoolean(7)));
        return new Overview(Mode.valueOf((String) setting.get("default_mode")),
                ((Number) setting.get("version")).intValue(), engines);
    }

    /** The mode new requests take; running requests keep theirs. */
    public Overview setDefaultMode(Actor actor, int version, Mode mode) {
        requireAdmin(actor);
        transactions.run(() -> {
            if (jdbc.update("""
                    UPDATE ai_engine_setting SET default_mode = ?, updated_by = ?, version = version + 1,
                        updated_at = UTC_TIMESTAMP(6) WHERE id = 1 AND version = ?
                    """, mode.name(), actor.userId(), version) != 1) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            audit.record(actor, "AI_ENGINE_DEFAULT_MODE_CHANGED", "ai_engine_setting", 1, Map.of("mode", mode.name()));
        });
        return overview();
    }

    /** A person declares an AI unavailable, for example because its subscription usage is used up. */
    public Overview markUnavailable(Actor actor, String engine, int version, String note, Instant resetAt) {
        requireAdmin(actor);
        requireEngine(engine);
        transactions.run(() -> {
            if (resetAt != null && !Boolean.TRUE.equals(jdbc.queryForObject("SELECT ? > UTC_TIMESTAMP(6)",
                    Boolean.class, Timestamp.from(resetAt)))) {
                throw ApiException.validation("resetAt", "must be in the future");
            }
            if (jdbc.update("""
                    UPDATE ai_engine_status SET state = 'UNAVAILABLE', reason = 'OPERATOR', note = ?, reset_at = ?,
                        updated_by = ?, version = version + 1, updated_at = UTC_TIMESTAMP(6)
                    WHERE engine = ? AND version = ?
                    """, note, resetAt == null ? null : Timestamp.from(resetAt), actor.userId(), engine,
                    version) != 1) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            var details = new LinkedHashMap<String, Object>();
            details.put("engine", engine);
            details.put("resetAt", resetAt == null ? "" : resetAt.toString());
            audit.record(actor, "AI_ENGINE_MARKED_UNAVAILABLE", "ai_engine_status", engine, details);
        });
        return overview();
    }

    public Overview restore(Actor actor, String engine, int version) {
        requireAdmin(actor);
        requireEngine(engine);
        transactions.run(() -> {
            if (jdbc.update("""
                    UPDATE ai_engine_status SET state = 'AVAILABLE', reason = NULL, note = NULL, reset_at = NULL,
                        updated_by = ?, version = version + 1, updated_at = UTC_TIMESTAMP(6)
                    WHERE engine = ? AND version = ?
                    """, actor.userId(), engine, version) != 1) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            audit.record(actor, "AI_ENGINE_RESTORED", "ai_engine_status", engine, Map.of("engine", engine));
        });
        return overview();
    }

    /** A person changes the mode of one request that is not finished; the next run that starts uses it. */
    public void setRequestMode(Actor actor, long requestId, Mode mode) {
        requireAdmin(actor);
        transactions.run(() -> {
            if (jdbc.update("""
                    UPDATE request_automation_grant SET engine_mode = ?, version = version + 1,
                        updated_at = UTC_TIMESTAMP(6)
                    WHERE production_request_id = ? AND state IN ('ACTIVE', 'PAUSED')
                    """, mode.name(), requestId) != 1) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
            audit.record(actor, "AI_ENGINE_REQUEST_MODE_CHANGED", "production_request", requestId,
                    Map.of("mode", mode.name()));
        });
    }

    /**
     * The CLI returned its documented usage-limit message: the AI is unavailable until a person restores it or sets a
     * reset time. Called inside the caller's transaction.
     */
    void usageLimited(String engine, long requestId) {
        requireEngine(engine);
        jdbc.update("""
                UPDATE ai_engine_status SET state = 'UNAVAILABLE', reason = 'USAGE_LIMIT',
                    note = 'documented usage-limit response', reset_at = NULL, updated_by = NULL,
                    version = version + 1, updated_at = UTC_TIMESTAMP(6)
                WHERE engine = ?
                """, engine);
        audit.record(Actor.system(), "AI_ENGINE_USAGE_LIMITED", "ai_engine_status", engine,
                Map.of("engine", engine, "requestId", requestId));
    }

    private static void requireEngine(String engine) {
        if (!CLAUDE.equals(engine) && !CODEX.equals(engine)) {
            throw ApiException.validation("engine", "must be CLAUDE or CODEX");
        }
    }

    private static void requireAdmin(Actor actor) {
        if (actor == null || actor.type() != AuditService.ActorType.ADMIN || actor.userId() == null) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
