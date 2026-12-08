package com.aistudio.production.edit;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

/**
 * Codex's independent review of Claude's {@code edit-plan-1} (V2-05C-IMPL8). Codex only reviews: it returns a verdict,
 * one result per fixed check and the issues it found, never a changed plan. The Worker wraps the review with the SHA-256
 * of the exact plan bytes it published ({@code edit-review-1}); the server applies a plan only when its own validation
 * passes and this review is a PASS bound to that plan, revision and input.
 */
public record EditReview(Verdict verdict, Map<Check, Result> checks, List<Issue> issues) {
    public static final String SCHEMA = "edit-review-1";

    public enum Verdict { PASS, REVISE, BLOCK }

    /** What the review must cover (work order §8). */
    public enum Check {
        NARRATION_TIMELINE, CUT_FRAMES, TRANSITIONS, ASSET_IDS, RIGHTS, ACTION_SOUND, SOUND_TIMING, SCHEMA, RENDERABLE
    }

    public enum Result { PASS, FAIL }

    public record Issue(Check check, String target, String message) {}

    /** The file the Worker publishes next to the plan. */
    public record Envelope(String schema, long requestId, int revision, String inputSha256, String planSha256,
            EditReview review) {}

    /**
     * Why the envelope cannot be used for this task and plan; empty when it can (its verdict still decides).
     *
     * @param planSha256 SHA-256 of the plan file bytes the server read
     */
    public static List<String> problems(Envelope envelope, EditTasks.Task task, String planSha256) {
        List<String> problems = new ArrayList<>();
        if (envelope == null || envelope.review() == null) {
            return List.of("review missing");
        }
        if (!SCHEMA.equals(envelope.schema())) {
            problems.add("review schema");
        }
        if (envelope.requestId() != task.requestId() || envelope.revision() != task.revision()
                || !task.inputSha256().equals(envelope.inputSha256())) {
            problems.add("review is for another edit revision");
        }
        if (!planSha256.equals(envelope.planSha256())) {
            problems.add("review is for another plan");
        }
        EditReview review = envelope.review();
        if (review.verdict() == null || review.checks() == null || review.issues() == null
                || !review.checks().keySet().equals(EnumSet.allOf(Check.class))
                || review.checks().containsValue(null)) {
            problems.add("review must give every check");
            return problems;
        }
        for (Issue issue : review.issues()) {
            if (issue == null || issue.check() == null || issue.message() == null || issue.message().isBlank()
                    || issue.message().length() > 500 || (issue.target() != null && issue.target().length() > 100)
                    || review.checks().get(issue.check()) != Result.FAIL) {
                problems.add("review issue");
                return problems;
            }
        }
        boolean failed = review.checks().containsValue(Result.FAIL);
        if (review.verdict() == Verdict.PASS ? failed || !review.issues().isEmpty()
                : !failed || review.issues().isEmpty()) {
            problems.add("review verdict contradicts its checks");
        }
        return problems;
    }

    /** A short reason for the rejected revision, shown to the author as data with the next revision. */
    public String reason() {
        return reason("CODEX");
    }

    /** @param reviewer the AI that actually reviewed (V28), so the reason never names another AI */
    public String reason(String reviewer) {
        StringBuilder text = new StringBuilder(reviewer).append('_').append(verdict.name()).append(':');
        for (Issue issue : issues) {
            text.append(' ').append(issue.check().name());
            if (issue.target() != null) {
                text.append('[').append(issue.target()).append(']');
            }
            text.append(' ').append(issue.message()).append(';');
        }
        return text.toString();
    }
}
