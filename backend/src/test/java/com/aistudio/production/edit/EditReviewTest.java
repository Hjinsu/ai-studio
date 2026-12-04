package com.aistudio.production.edit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aistudio.production.edit.EditReview.Check;
import com.aistudio.production.edit.EditReview.Issue;
import com.aistudio.production.edit.EditReview.Result;
import com.aistudio.production.edit.EditReview.Verdict;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Codex's edit-plan review is usable only when complete, consistent and bound to this plan, revision and input. */
class EditReviewTest {
    private static final String INPUT = "1".repeat(64);
    private static final String PLAN = "2".repeat(64);
    private static final EditTasks.Task TASK = new EditTasks.Task(5, 7, 2, "{}", INPUT, "ISSUED", null, null);

    private static Map<Check, Result> checks(Check failed) {
        Map<Check, Result> checks = new EnumMap<>(Check.class);
        for (Check check : Check.values()) {
            checks.put(check, check == failed ? Result.FAIL : Result.PASS);
        }
        return checks;
    }

    private static EditReview.Envelope envelope(EditReview review) {
        return new EditReview.Envelope(EditReview.SCHEMA, 7, 2, INPUT, PLAN, review);
    }

    @Test
    void aCompletePassBoundToThePlanIsUsable() {
        assertThat(EditReview.problems(envelope(new EditReview(Verdict.PASS, checks(null), List.of())), TASK, PLAN))
                .isEmpty();
    }

    @Test
    void aReviseNamesTheFailedCheckAndBecomesTheNextRevisionsFeedback() {
        var review = new EditReview(Verdict.REVISE, checks(Check.ACTION_SOUND),
                List.of(new Issue(Check.ACTION_SOUND, "shot-2", "metal hit on a wooden table")));
        assertThat(EditReview.problems(envelope(review), TASK, PLAN)).isEmpty();
        assertThat(review.reason()).isEqualTo("CODEX_REVISE: ACTION_SOUND[shot-2] metal hit on a wooden table;");
    }

    @Test
    void aReviewForAnotherPlanRevisionOrInputIsRejected() {
        var pass = new EditReview(Verdict.PASS, checks(null), List.of());
        assertThat(EditReview.problems(envelope(pass), TASK, "3".repeat(64))).contains("review is for another plan");
        assertThat(EditReview.problems(new EditReview.Envelope(EditReview.SCHEMA, 7, 1, INPUT, PLAN, pass), TASK, PLAN))
                .contains("review is for another edit revision");
        assertThat(EditReview.problems(new EditReview.Envelope(EditReview.SCHEMA, 8, 2, INPUT, PLAN, pass), TASK, PLAN))
                .contains("review is for another edit revision");
        assertThat(EditReview.problems(new EditReview.Envelope("edit-review-0", 7, 2, INPUT, PLAN, pass), TASK, PLAN))
                .contains("review schema");
        assertThat(EditReview.problems(null, TASK, PLAN)).containsExactly("review missing");
    }

    @Test
    void anIncompleteOrContradictoryReviewIsNeverAPass() {
        var partial = new EnumMap<>(checks(null));
        partial.remove(Check.RIGHTS);
        assertThat(EditReview.problems(envelope(new EditReview(Verdict.PASS, partial, List.of())), TASK, PLAN))
                .contains("review must give every check");
        assertThat(EditReview.problems(envelope(new EditReview(Verdict.PASS, checks(Check.RIGHTS), List.of(
                new Issue(Check.RIGHTS, null, "unlicensed")))), TASK, PLAN))
                .contains("review verdict contradicts its checks");
        assertThat(EditReview.problems(envelope(new EditReview(Verdict.BLOCK, checks(null), List.of())), TASK, PLAN))
                .contains("review verdict contradicts its checks");
        assertThat(EditReview.problems(envelope(new EditReview(Verdict.REVISE, checks(Check.CUT_FRAMES), List.of(
                new Issue(Check.SOUND_TIMING, null, "late")))), TASK, PLAN)).contains("review issue");
    }

    @Test
    void anUnknownFieldOrVerdictCannotBeRead() {
        var strict = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        String base = "{\"schema\":\"edit-review-1\",\"requestId\":7,\"revision\":2,\"inputSha256\":\"%s\","
                + "\"planSha256\":\"%s\",\"review\":{\"verdict\":\"%s\",\"checks\":{},\"issues\":[]%s}}";
        assertThat(readable(strict, base.formatted(INPUT, PLAN, "PASS", ""))).isTrue();
        assertThat(readable(strict, base.formatted(INPUT, PLAN, "APPROVE", ""))).isFalse();
        assertThat(readable(strict, base.formatted(INPUT, PLAN, "PASS", ",\"plan\":{}"))).isFalse();
    }

    private static boolean readable(JsonMapper mapper, String text) {
        try {
            mapper.readValue(text, EditReview.Envelope.class);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
