package com.aistudio.production.script;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code script-verdict-1}: what an independent reviewer returned. The server re-adds the score and applies its own
 * thresholds; the reviewer's verdict word alone never approves a script.
 */
public record ScriptVerdict(Word verdict, int score, Map<String, Integer> criteriaScores, List<String> blockingIssues,
        List<String> revisionRequests, String reviewer, String policyVersion, String reviewedScriptHash,
        String evidenceHash) {
    public enum Word { PASS, REVISE, REWRITE, BLOCK, UNCERTAIN }

    public enum Decision { APPROVED, REVISION_REQUIRED, BLOCKED, HOLD_HUMAN, NOT_APPLIED }

    /** Frozen into the Worker instructions of {@code worker-output-2}; a verdict by anyone else is not the one issued. */
    public static final String REVIEWER = "codex";
    public static final String POLICY = "script-verdict-1";

    /**
     * The one review a script revision waits for.
     *
     * @param exchange identity of the issued exchange; its verdict never counts for a revision of another one, even when
     *        both hold the same text (I-RV-03)
     */
    public record Issued(String exchange, String reviewer, String policyVersion) {
        public Issued {
            if (exchange == null || exchange.isBlank() || exchange.length() > 64 || reviewer == null || reviewer.isBlank()
                    || reviewer.length() > 64 || reviewer.startsWith("human:") || policyVersion == null
                    || policyVersion.isBlank() || policyVersion.length() > 64) {
                throw new IllegalArgumentException("An issued review names its exchange, reviewer and policy");
            }
        }

        public static Issued worker(long exchangeId) {
            return new Issued("worker:" + exchangeId, REVIEWER, POLICY);
        }

        /**
         * @param reviewer the AI that actually ran the review slot, lower case ({@code codex} or {@code claude}, V28);
         *        null for an exchange without a recorded Worker run, which was reviewed by Codex
         */
        public static Issued worker(long exchangeId, String reviewer) {
            if (reviewer != null && !REVIEWER.equals(reviewer) && !"claude".equals(reviewer)) {
                throw new IllegalArgumentException("Unknown script reviewer");
            }
            return new Issued("worker:" + exchangeId, reviewer == null ? REVIEWER : reviewer, POLICY);
        }
    }

    public static final int PASS_SCORE = 90;

    /** Seven criteria, 100 points (U6). */
    public static final Map<String, Integer> MAXIMUM = Map.of("facts", 25, "hook", 20, "storytelling", 15,
            "retention", 15, "delivery", 10, "originality", 10, "channelFit", 5);

    public ScriptVerdict {
        criteriaScores = criteriaScores == null ? Map.of()
                : Collections.unmodifiableMap(new HashMap<>(criteriaScores));
        blockingIssues = blockingIssues == null ? List.of()
                : blockingIssues.stream().map(String::valueOf).toList();
        revisionRequests = revisionRequests == null ? List.of()
                : revisionRequests.stream().map(String::valueOf).toList();
    }

    /** A verdict whose arithmetic or criteria do not hold is not a review at all. */
    boolean wellFormed() {
        return verdict != null && criteriaScores.keySet().equals(MAXIMUM.keySet())
                && criteriaScores.entrySet().stream().allMatch(e -> e.getValue() != null && e.getValue() >= 0
                        && e.getValue() <= MAXIMUM.get(e.getKey()))
                && criteriaScores.values().stream().mapToInt(Integer::intValue).sum() == score
                && reviewer != null && !reviewer.isBlank() && reviewer.length() <= 64
                && policyVersion != null && !policyVersion.isBlank() && policyVersion.length() <= 64;
    }

    int boundedScore() {
        return Math.max(0, Math.min(100, score));
    }

    /** @param serverPassed the deterministic server review of the same script; @param revisionsLeft automatic ones */
    Decision decide(boolean serverPassed, boolean revisionsLeft) {
        if (verdict == Word.BLOCK || !blockingIssues.isEmpty()) {
            return Decision.BLOCKED;
        }
        if (!wellFormed() || verdict == Word.UNCERTAIN) {
            return Decision.HOLD_HUMAN;
        }
        if (verdict == Word.PASS && score >= PASS_SCORE && serverPassed) {
            return Decision.APPROVED;
        }
        return revisionsLeft ? Decision.REVISION_REQUIRED : Decision.HOLD_HUMAN;
    }
}
