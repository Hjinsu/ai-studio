package com.aistudio.production.localworker;

import java.util.function.Predicate;

import org.springframework.jdbc.core.JdbcTemplate;

import com.aistudio.content.command.CanonicalJson;

/** Validated results. Writes participate in the request-locked adoption transaction. */
final class PlanningCandidates {
    static final int TARGET_SCORE = 80;

    record Scope(long requestId, String kind, long id, String inputHash, String policyHash) {}
    record Run(long job, int attempt, long epoch) {}
    record Candidate(long id, Run run, String authorHash, String reviewHash, String body, String review, Integer score) {}

    private final JdbcTemplate jdbc;

    PlanningCandidates(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void save(Scope scope, Run run, String authorHash, String review, String body, Integer score) {
        if (jdbc.update("""
                INSERT INTO v8_planning_candidate
                    (review_run_id, scope_id, input_hash, policy_hash, author_hash, review_hash, body_json, review_json, score)
                SELECT w.id, ?, ?, ?, ?, ?, ?, ?, ? FROM worker_run w
                WHERE w.production_request_id = ? AND w.exchange_kind = ? AND w.job_id = ?
                  AND w.exchange_attempt = ? AND w.lease_epoch = ? AND w.role = 'CODEX'
                  AND w.exit_class = 'OK' AND w.state = 'EXITED'
                """, scope.id(), scope.inputHash(), scope.policyHash(), authorHash, CanonicalJson.sha256Hex(review),
                body, review, score, scope.requestId(), scope.kind(), run.job(), run.attempt(), run.epoch()) != 1) {
            throw new IllegalStateException("Planning review is no longer eligible");
        }
    }

    Candidate best(Scope scope) {
        return best(scope, candidate -> true);
    }

    Candidate best(Scope scope, Predicate<Candidate> eligible) {
        return jdbc.query("""
                SELECT c.id, w.job_id, w.exchange_attempt, w.lease_epoch, c.author_hash, c.review_hash, c.body_json, c.review_json, c.score
                FROM v8_planning_candidate c JOIN worker_run w ON w.id = c.review_run_id
                WHERE w.production_request_id = ? AND w.exchange_kind = ? AND c.scope_id = ?
                  AND BINARY c.input_hash = ? AND BINARY c.policy_hash = ? AND c.selected_by_run_id IS NULL
                  AND w.state = 'PUBLISHED' AND w.exit_class = 'OK'
                ORDER BY c.score DESC, c.id
                """, (rs, n) -> new Candidate(rs.getLong(1), new Run(rs.getLong(2), rs.getInt(3), rs.getLong(4)),
                rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getObject(9, Integer.class)),
                scope.requestId(), scope.kind(), scope.id(), scope.inputHash(), scope.policyHash())
                .stream().filter(eligible).findFirst().orElse(null);
    }

    void select(Scope scope, Candidate candidate, Run decidingRun) {
        if (jdbc.update("""
                UPDATE v8_planning_candidate c JOIN worker_run w
                  ON w.production_request_id = ? AND w.exchange_kind = ? AND w.job_id = ?
                  AND w.exchange_attempt = ? AND w.lease_epoch = ? AND w.role = 'CODEX'
                SET c.selected_by_run_id = w.id WHERE c.id = ? AND c.selected_by_run_id IS NULL
                """, scope.requestId(), scope.kind(), decidingRun.job(), decidingRun.attempt(),
                decidingRun.epoch(), candidate.id()) != 1) {
            throw new IllegalStateException("Planning candidate was already selected");
        }
    }
}
