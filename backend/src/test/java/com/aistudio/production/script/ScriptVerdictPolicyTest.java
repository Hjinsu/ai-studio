package com.aistudio.production.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.script.ScriptVerdict.Decision;
import com.aistudio.production.script.ScriptVerdict.Word;

/**
 * 2026-12-10 (user-approved): {@code script-verdict-2} passes a PASS from 80 without required fixes, gives creative
 * quality one automatic revision and then a person, and never lets a person approve past a failed server check.
 * {@code script-verdict-1} keeps its 90-point rule.
 */
class ScriptVerdictPolicyTest {
    private static final String HASH = "a".repeat(64);

    @Test
    void anEightyNinePointPassWithoutRequiredFixesIsApprovedUnderVersionTwoOnly() {
        assertThat(second(Word.PASS, 89, List.of(), List.of("A sharper last line.")).decide(true, true, true))
                .isEqualTo(Decision.APPROVED);
        assertThat(second(Word.PASS, 80, List.of(), List.of()).decide(true, false, false)).isEqualTo(Decision.APPROVED);
        // version 1 keeps 90
        assertThat(first(Word.PASS, 89).decide(true, true)).isEqualTo(Decision.REVISION_REQUIRED);
        assertThat(first(Word.PASS, 90).decide(true, true)).isEqualTo(Decision.APPROVED);
    }

    @Test
    void creativeQualityGetsOneRevisionAndThenAPerson() {
        var low = second(Word.REVISE, 72, List.of("s2: the ending answers nothing."), List.of());
        assertThat(low.decide(true, true, true)).isEqualTo(Decision.REVISION_REQUIRED);
        assertThat(low.decide(true, false, true)).isEqualTo(Decision.HOLD_HUMAN);
        assertThat(second(Word.PASS, 79, List.of(), List.of()).decide(true, false, true)).isEqualTo(Decision.HOLD_HUMAN);
        // a PASS that still names a required fix is not a pass
        assertThat(second(Word.PASS, 95, List.of("s3: a number without a claim."), List.of())
                .decide(true, false, true)).isEqualTo(Decision.HOLD_HUMAN);
        // suggestions never hold a script
        assertThat(second(Word.PASS, 85, List.of(), List.of("Try a callback.", "Shorter hook.")).decide(true, false, true))
                .isEqualTo(Decision.APPROVED);
    }

    @Test
    void aFailedServerCheckIsRewrittenWhileAttemptsLastAndOtherwiseBlockedNeverHeld() {
        var perfect = second(Word.PASS, 100, List.of(), List.of());
        assertThat(perfect.decide(false, false, true)).isEqualTo(Decision.REVISION_REQUIRED);
        assertThat(perfect.decide(false, false, false)).isEqualTo(Decision.BLOCKED);
        assertThat(second(Word.UNCERTAIN, 60, List.of(), List.of()).decide(false, true, false))
                .isEqualTo(Decision.BLOCKED);
        // version 1 still holds it for a person, whose approval the server check then refuses
        assertThat(first(Word.PASS, 100).decide(false, false)).isEqualTo(Decision.HOLD_HUMAN);
    }

    @Test
    void blockingIssuesAndUncertainVerdictsKeepTheirMeaning() {
        var blocked = new ScriptVerdict(Word.REVISE, 90, scores(90), List.of("Names a real person falsely."), List.of(),
                List.of(), "codex", ScriptVerdict.POLICY_2, HASH, HASH);
        assertThat(blocked.decide(true, true, true)).isEqualTo(Decision.BLOCKED);
        assertThat(second(Word.UNCERTAIN, 85, List.of(), List.of()).decide(true, true, true))
                .isEqualTo(Decision.HOLD_HUMAN);
    }

    @Test
    void eachPolicyHasItsOwnShape() {
        // version 2 needs the suggestions list, version 1 must not carry it
        var missing = new ScriptVerdict(Word.PASS, 90, scores(90), List.of(), List.of(), null, "codex",
                ScriptVerdict.POLICY_2, HASH, HASH);
        assertThat(missing.decide(true, true, true)).isEqualTo(Decision.HOLD_HUMAN);
        var extra = new ScriptVerdict(Word.PASS, 95, scores(95), List.of(), List.of(), List.of(), "codex",
                ScriptVerdict.POLICY, HASH, HASH);
        assertThat(extra.decide(true, true)).isEqualTo(Decision.HOLD_HUMAN);
        // a score that is not the sum of its criteria is not a review
        var arithmetic = new ScriptVerdict(Word.PASS, 99, scores(90), List.of(), List.of(), List.of(), "codex",
                ScriptVerdict.POLICY_2, HASH, HASH);
        assertThat(arithmetic.decide(true, true, true)).isEqualTo(Decision.HOLD_HUMAN);
        // the canonical text of a version 1 verdict is unchanged: no suggestions key
        assertThat(PlanningJson.encode(first(Word.PASS, 90)).json()).doesNotContain("suggestions");
        assertThat(PlanningJson.encode(second(Word.PASS, 90, List.of(), List.of())).json()).contains("\"suggestions\":[]");
    }

    @Test
    void anIssuedReviewNamesAKnownPolicy() {
        assertThat(ScriptVerdict.Issued.worker(7, "claude", ScriptVerdict.POLICY_2).policyVersion())
                .isEqualTo(ScriptVerdict.POLICY_2);
        assertThat(ScriptVerdict.Issued.worker(7, null).policyVersion()).isEqualTo(ScriptVerdict.POLICY);
        assertThatThrownBy(() -> ScriptVerdict.Issued.worker(7, "codex", "script-verdict-9"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static ScriptVerdict first(Word word, int score) {
        return new ScriptVerdict(word, score, scores(score), List.of(), List.of(), "codex", ScriptVerdict.POLICY, HASH,
                HASH);
    }

    private static ScriptVerdict second(Word word, int score, List<String> required, List<String> suggestions) {
        return new ScriptVerdict(word, score, scores(score), List.of(), required, suggestions, "codex",
                ScriptVerdict.POLICY_2, HASH, HASH);
    }

    /** Criteria that add up to {@code total}, filled in the fixed order. */
    private static Map<String, Integer> scores(int total) {
        Map<String, Integer> scores = new HashMap<>();
        int left = total;
        for (String key : List.of("facts", "hook", "storytelling", "retention", "delivery", "originality", "channelFit")) {
            int value = Math.min(left, ScriptVerdict.MAXIMUM.get(key));
            scores.put(key, value);
            left -= value;
        }
        return scores;
    }
}
