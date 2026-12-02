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
