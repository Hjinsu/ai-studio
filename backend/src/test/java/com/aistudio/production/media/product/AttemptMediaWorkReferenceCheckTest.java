package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.contract.ProductionSpec.Character;
import com.aistudio.production.contract.ProductionSpec.Reference;
import com.aistudio.production.contract.ProductionSpec.Scene;
import com.aistudio.production.contract.ProductionSpec.Shot;
import com.aistudio.production.contract.ProductionSpec.View;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionPlanning.Segment;

/** The REAL pre-check: character references for character shots only; text-only shots need the approved text route. */
class AttemptMediaWorkReferenceCheckTest {
    private static final Script SCRIPT = new Script("en", List.of(
            new Segment("S1", "The little robot looks up at the moon.", List.of()),
            new Segment("S2", "Then it waits for an answer all night.", List.of())), List.of("S1"), 8000, "t", "e");
    private static final Reference FRONT = new Reference("NOVA", "1.1", View.FRONT, "front.png", "f".repeat(64), true);
    private static final Shot NOVA = new Shot("A", List.of("S1"), "a robot on a hill", "looks up",
            List.of(new Character("NOVA", "1.1", View.FRONT, "stands", "looks up")), List.of("mouth"), 0);
    private static final Shot SKY = new Shot("B", List.of("S2"), "a quiet night sky", "stars turn", List.of(), List.of(), 0);

    private static AttemptMediaWork.Plan plan(List<Reference> catalog, Shot... shots) {
        var scenes = new java.util.ArrayList<Scene>();
        for (int i = 0; i < shots.length; i++) {
            scenes.add(new Scene(Integer.toString(i + 1), "beat", shots[i].segmentIds(), List.of(shots[i])));
        }
        var spec = new ProductionSpec("h", "calm", List.copyOf(scenes), null, null, null, null);
        return new AttemptMediaWork.Plan(SCRIPT, "h", spec, "s", catalog, 0);
    }

    @Test
    void aShotWithoutACharacterHoldsOnlyWhileTheTextRouteIsUnapproved() {
        var plan = plan(List.of(FRONT), NOVA, SKY);
        assertThat(AttemptMediaWork.referencesMissing(plan, false)).isTrue();
        assertThat(AttemptMediaWork.referencesMissing(plan, true)).isFalse();
        assertThat(AttemptMediaWork.referencesMissing(plan(List.of(FRONT), NOVA), false)).isFalse();
    }

    @Test
    void aCharacterShotStillNeedsItsApprovedReferenceWhateverTheTextRoute() {
        assertThatThrownBy(() -> AttemptMediaWork.referencesMissing(plan(List.of(), NOVA, SKY), true))
                .isInstanceOf(IllegalStateException.class);
    }
}
