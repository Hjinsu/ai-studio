package com.aistudio.production.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionPlanning.Segment;
import com.aistudio.production.contract.ProductionSpec.Character;
import com.aistudio.production.contract.ProductionSpec.Decision;
import com.aistudio.production.contract.ProductionSpec.Pause;
import com.aistudio.production.contract.ProductionSpec.Reference;
import com.aistudio.production.contract.ProductionSpec.Scene;
import com.aistudio.production.contract.ProductionSpec.Shot;
import com.aistudio.production.contract.ProductionSpec.Thumbnail;
import com.aistudio.production.contract.ProductionSpec.View;

class ProductionSpecTest {
    private static final String HASH = "a".repeat(64);
    private static final Script SCRIPT = new Script("en", List.of(new Segment("S1", "The moon is 3 days away.", List.of()),
            new Segment("S2", "Nobody waited.", List.of())), List.of("S1"), 5000, "t", "e");
    private static final Character NOVA = new Character("NOVA", "1.0", View.FRONT, "stands", "waves");
    private static final List<Reference> CATALOG = List.of(
            new Reference("NOVA", "1.0", View.FRONT, "1".repeat(64), true),
            new Reference("NOVA", "1.0", View.SIDE, "2".repeat(64), false));

    @Test
    void aCompleteSpecificationPasses() {
        assertThat(review(spec(shot("A", "S1", List.of(NOVA)), shot("B", "S2", List.of()))).findings()).isEmpty();
    }

    @Test
    void brokenContractsAreBlocked() {
        Shot a = shot("A", "S1", List.of(NOVA));
        Shot b = shot("B", "S2", List.of());
        assertThat(codes(new ProductionSpec("b".repeat(64), "m", spec(a, b).scenes(), null, null, null, null)))
                .containsExactly("SPEC_SCRIPT_MISMATCH");
        assertThat(codes(spec(a, shot("B", "S1", List.of())))).contains("SPEC_SEGMENT_COVERAGE");
        assertThat(codes(spec(a, shot("A", "S2", List.of())))).contains("SPEC_SHOT_INCOMPLETE");
        assertThat(codes(spec(a, new Shot("B", List.of("S2"), " ", "v", null, null, 0)))).contains("SPEC_SHOT_INCOMPLETE");
        assertThat(codes(new ProductionSpec(HASH, "m", spec(a, b).scenes(), List.of(new Pause("S9", 300, "beat")),
                List.of("absent"), new Thumbnail("Z", "x", List.of()), null)))
                .containsExactly("SPEC_PAUSE_INVALID", "SPEC_EMPHASIS_NOT_IN_SCRIPT", "SPEC_THUMBNAIL_INVALID");
    }

    @Test
    void onlyTheApprovedReferenceOfTheExactVersionAndViewIsUsable() {
        Shot side = shot("A", "S1", List.of(new Character("NOVA", "1.0", View.SIDE, "p", "a")));
        Shot version = shot("A", "S1", List.of(new Character("NOVA", "1.1", View.FRONT, "p", "a")));
        assertThat(codes(spec(side, shot("B", "S2", List.of())))).containsExactly("SPEC_REFERENCE_UNAPPROVED");
        assertThat(codes(spec(version, shot("B", "S2", List.of())))).containsExactly("SPEC_REFERENCE_UNAPPROVED");
        assertThatThrownBy(() -> ProductionSpec.references(side, CATALOG)).isInstanceOf(IllegalStateException.class);
        assertThat(ProductionSpec.references(shot("A", "S1", List.of(NOVA)), CATALOG)).containsExactly("1".repeat(64));
        assertThat(ProductionSpec.references(shot("B", "S2", List.of()), CATALOG)).isEmpty();
    }

    @Test
    void riskWaitsForAPersonAndABlockWins() {
        Shot newFact = new Shot("B", List.of("S2"), "a clock showing 9:45", "v", null, null, 0);
        Shot known = new Shot("B", List.of("S2"), "3 moons", "v", null, null, 0);
        Shot a = shot("A", "S1", List.of(NOVA));
        assertThat(review(spec(a, newFact)).decision()).isEqualTo(Decision.HOLD_HUMAN);
        assertThat(review(spec(a, known)).decision()).isEqualTo(Decision.PASS);
        assertThat(review(new ProductionSpec(HASH, "m", spec(a, known).scenes(), null, null, null, List.of("injury")))
                .decision()).isEqualTo(Decision.HOLD_HUMAN);
        assertThat(review(new ProductionSpec("b".repeat(64), "m", spec(a, newFact).scenes(), null, null, null, null))
                .decision()).isEqualTo(Decision.BLOCK);
    }

    @Test
    void expertReviewedSpecChecksExplicitReferencesAndRiskWithoutReadingPromptMeaning() {
        Shot a = shot("A", "S1", List.of(NOVA));
        Shot b = new Shot("B", List.of("S2"), "a studio clock at 9:45", "NOVA on a sign", null, null, 0);
        var plan = spec(a, b);
        assertThat(plan.review(SCRIPT, HASH, CATALOG, true).decision()).isEqualTo(Decision.PASS);
        assertThat(plan.review(SCRIPT, HASH, List.of(), true).findings()).extracting(ProductionSpec.Finding::code)
                .containsExactly("SPEC_REFERENCE_UNAPPROVED");
        var risk = new ProductionSpec(HASH, "m", plan.scenes(), null, null, null, List.of("injury"));
        assertThat(risk.review(SCRIPT, HASH, CATALOG, true).decision()).isEqualTo(Decision.HOLD_HUMAN);
    }

    @Test
    void theReferenceFileTheStartImageAndTheLengthAreInputIdentity() {
        Shot a = shot("A", "S1", List.of(NOVA));
        String image = ProductionSpec.imageInput(a, CATALOG);
        assertThat(ProductionSpec.imageInput(a, List.of(new Reference("NOVA", "1.0", View.FRONT, "3".repeat(64), true))))
                .isNotEqualTo(image);
        assertThat(ProductionSpec.videoInput(a, "4".repeat(64), 5, CATALOG))
                .isNotEqualTo(ProductionSpec.videoInput(a, "5".repeat(64), 5, CATALOG))
                .isNotEqualTo(ProductionSpec.videoInput(a, "4".repeat(64), 10, CATALOG))
                .isNotEqualTo(ProductionSpec.videoInput(a, "4".repeat(64), 5,
                        List.of(new Reference("NOVA", "1.0", View.FRONT, "3".repeat(64), true))));
    }

    @Test
    void aCharacterNamedOnlyInAPromptIsBlocked() {
        Shot a = shot("A", "S1", List.of(NOVA));
        for (String prompt : List.of("NOVA waves", "nova on the moon", "노바가 손을 흔든다")) {
            Shot invented = new Shot("B", List.of("S2"), "a field", prompt, List.of(), List.of(), 0);
            assertThat(codes(spec(a, invented))).containsExactly("SPEC_REFERENCE_MISSING");
            assertThat(spec(shot("A", "S1", List.of()), invented).review(SCRIPT, HASH, List.of()).findings())
                    .extracting(ProductionSpec.Finding::code).containsExactly("SPEC_REFERENCE_MISSING");
        }
        assertThat(codes(spec(a, new Shot("B", List.of("S2"), "IFNOVA studio light", "a supernova", List.of(), List.of(),
                0)))).isEmpty();
        assertThat(codes(spec(new Shot("A", List.of("S1"), "NOVA waves", "v", List.of(NOVA), List.of(), 0),
                shot("B", "S2", List.of())))).isEmpty();
    }

    private static ProductionSpec.Review review(ProductionSpec spec) {
        return spec.review(SCRIPT, HASH, CATALOG);
    }

    private static List<String> codes(ProductionSpec spec) {
        return review(spec).findings().stream().map(ProductionSpec.Finding::code).distinct().toList();
    }

    private static Shot shot(String id, String segment, List<Character> characters) {
        return new Shot(id, List.of(segment), "a quiet field", "slow push", characters, List.of("text"), 0);
    }

    private static ProductionSpec spec(Shot first, Shot second) {
        return new ProductionSpec(HASH, "calm", List.of(new Scene("1", "open", first.segmentIds(), List.of(first)),
                new Scene("2", "close", second.segmentIds(), List.of(second))), null, null, null, null);
    }
}
