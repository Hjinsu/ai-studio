package com.aistudio.production.stage;

import static com.aistudio.production.stage.PlanningTestSupport.blocks;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.ProductionDiscovery.EvidencePlan;
import com.aistudio.production.contract.ProductionPlanning.Claim;
import com.aistudio.production.contract.ProductionPlanning.ClaimKind;
import com.aistudio.production.contract.ProductionPlanning.EvidenceRef;
import com.aistudio.production.contract.ProductionPlanning.InputVersion;
import com.aistudio.production.contract.ProductionPlanning.Investigation;
import com.aistudio.production.contract.ProductionPlanning.Relation;
import com.aistudio.production.contract.ProductionPlanning.Research;
import com.aistudio.production.contract.ProductionPlanning.ResearchInput;
import com.aistudio.production.contract.ProductionPlanning.ResultRef;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionPlanning.ScriptInput;
import com.aistudio.production.contract.ProductionPlanning.Segment;
import com.aistudio.production.contract.ProductionPlanning.Source;
import com.aistudio.production.contract.ProductionPlanning.SourceOrigin;
import com.aistudio.production.contract.ProductionPlanning.SourceStatus;
import com.aistudio.production.contract.ProductionPlanning.Validation;
import com.aistudio.production.contract.ProductionStage;

/**
 * V2-05C-WHATIF: can RESEARCH and SCRIPT express an impossible premise and the reasoning from it with the existing
 * contracts and server rules, without loosening them? The premise is a SCENARIO, the real principle a supported FACT,
 * the consequence a HYPOTHESIS; the script frames consequences with would/could and links the principle.
 */
class WhatIfPlanningReviewTest {
    private static final InputVersion WORKER = new InputVersion("planning-prompt-1", "planning-rules-1",
            "subscription-worker-1");
    private static final String QUESTION = "What happens to a pond if ice sinks instead of floating?";
    private static final String ANGLE = "Suppose solid ice were denser than liquid water. Most people expect only "
            + "drinks to change; density and heat principles suggest ponds would freeze from the bottom up.";
    private static final String DOC_TEXT = "Liquid water is densest at about 4 °C. Ice is less dense than liquid "
            + "water, so it floats and forms a layer on the surface that insulates the water below.";
    private static final String DOC_HASH = CanonicalJson.sha256Hex(DOC_TEXT);
    private static final TrustedDocuments HELD = hash -> DOC_HASH.equals(hash)
            ? Optional.of(new TrustedDocuments.Document(DOC_HASH, "https://lakes.example.edu/ice", "Lake ice",
                    "Example University", DOC_TEXT, false))
            : Optional.empty();
    private static final TrustedDocuments NONE = hash -> Optional.empty();
    private static final List<EvidencePlan> PLAN = List.of(
            new EvidencePlan("UNIVERSITY_EXPLAINER", "Why is ice less dense than liquid water?"),
            new EvidencePlan("TEXTBOOK", "How does the density of water change between freezing and four degrees "
                    + "Celsius?"));

    private final ResearchInput input = new ResearchInput(PlanningTestSupport.snapshot(), WORKER, 2, "c".repeat(64),
            QUESTION, ANGLE, List.of("NOVA drops an ice cube", "The pond freezes upward"), PLAN, List.of());

    private static Claim premise() {
        return new Claim("p1", ClaimKind.SCENARIO, "Suppose solid ice were denser than liquid water.", List.of(),
                "A premise chosen for the story; real ice floats. The scenario stops applying to anything that "
                        + "depends on the real crystal structure of ice.");
    }

    private static Claim principle() {
        return new Claim("f1", ClaimKind.FACT, "Liquid water is densest at about 4 °C.", List.of(new EvidenceRef(
                "s1", "paragraph 1", "Liquid water is densest at about 4 °C.", Relation.SUPPORTS)), null);
    }

    private static Claim consequence(String uncertainty) {
        return new Claim("h1", ClaimKind.HYPOTHESIS, "A pond would freeze from the bottom up as sinking ice piles up.",
                List.of(), uncertainty);
    }

    private static Source held() {
        return new Source("s1", SourceOrigin.RETRIEVED, SourceStatus.VERIFIED, "https://lakes.example.edu/ice",
                "Lake ice", "Example University", "2026-12-08T00:00:00Z", DOC_HASH);
    }

    private static Research research(List<Claim> claims, List<Source> sources) {
        return new Research(QUESTION, ANGLE, List.of(new Investigation("i1", PLAN.get(0).searchQuestion(), null,
                "ANSWERED"), new Investigation("i2", PLAN.get(1).searchQuestion(), null, "ANSWERED")), claims, sources,
                List.of("The premise is imagined; consequences are reasoned from real density and heat principles."),
                claims.stream().filter(c -> c.kind() != ClaimKind.UNVERIFIED).map(Claim::id).toList());
    }

    private static final Research WHAT_IF = research(List.of(premise(), principle(),
            consequence("Inferred from the density ordering; currents and depth could change the details.")),
            List.of(held()));

    @Test
    void anImpossiblePremiseResearchedFromARealPrincipleIsAccepted() {
        assertThat(blocks(new ResearchReview(HELD).review(input, WHAT_IF))).isEmpty();
    }

    @Test
    void researchStillBlocksMissingUncertaintyFalseVerificationAndMissingHeldEvidence() {
        var unframed = research(List.of(premise(), principle(), consequence(" ")), List.of(held()));
        assertThat(blocks(new ResearchReview(HELD).review(input, unframed))).contains("CLAIM_UNCERTAINTY_MISSING");

        // A source the server does not hold cannot be marked VERIFIED.
        var invented = new Source("s1", SourceOrigin.RETRIEVED, SourceStatus.VERIFIED, "https://journal.example.org/x",
                "Invented paper", "Invented", "2026-12-08T00:00:00Z", "d".repeat(64));
        assertThat(blocks(new ResearchReview(HELD).review(input, research(WHAT_IF.claims(), List.of(invented)))))
                .contains("SOURCE_FALSE_VERIFICATION", "SOURCE_NOT_FOUND", "CORE_EVIDENCE_INSUFFICIENT");

        // A quote that is not in the held document is not support.
        var misquoted = new Claim("f1", ClaimKind.FACT, "Liquid water is densest at about 4 °C.", List.of(
                new EvidenceRef("s1", "paragraph 1", "Ice always sinks.", Relation.SUPPORTS)), null);
        assertThat(blocks(new ResearchReview(HELD).review(input, research(List.of(premise(), misquoted,
                consequence("Inferred.")), List.of(held()))))).contains("QUOTE_NOT_FOUND");

        // Operational gap (reported, not bypassed): with no server-held document the real principle cannot be
        // supported, so even a correctly framed what-if is blocked before SCRIPT.
        var hint = new Source("s1", SourceOrigin.MODEL_HINT, SourceStatus.UNVERIFIED, null, null, null, null, null);
        assertThat(blocks(new ResearchReview(NONE).review(input, research(WHAT_IF.claims(), List.of(hint)))))
                .containsExactly("CORE_EVIDENCE_INSUFFICIENT");
    }

    @Test
    void aWhatIfScriptPassesWhenConsequencesAreFramedAndThePrincipleIsLinked() {
        var script = script(List.of(
                new Segment("s1", "What if ice sank like a stone?", List.of()),
                new Segment("s2", "NOVA drops an ice cube into a glass. It plunges straight to the bottom.", List.of()),
                new Segment("s3", "In our world, liquid water is densest at about four degrees Celsius.",
                        List.of("f1")),
                new Segment("s4", "In this world, the pond would freeze from the bottom up. Each new skin of ice "
                        + "would crack off and sink.", List.of("p1", "h1")),
                new Segment("s5", "NOVA lays a wide board on the water like a lid and nods slowly.", List.of())));
        assertThat(scriptBlocks(script)).isEmpty();
    }

    @Test
    void aScriptStillCannotStateAConsequenceOrAnUnlinkedCauseAsFact() {
        var flat = script(List.of(
                new Segment("s1", "What if ice sank like a stone?", List.of()),
                new Segment("s2", "In this world, the pond freezes from the bottom up.", List.of("p1", "h1")),
                new Segment("s3", "Ice floats because it is less dense than water.", List.of()),
                new Segment("s4", "NOVA lays a wide board on the water like a lid and nods slowly.", List.of())));
        assertThat(scriptBlocks(flat)).contains("HYPOTHESIS_AS_FACT", "UNSUPPORTED_ASSERTION");
    }

    /** The v2-media-3 script rules: duration limits are replaced by the 180-second maximum (U17), all else applies. */
    private List<String> scriptBlocks(Script script) {
        var scriptInput = new ScriptInput(PlanningTestSupport.snapshot(), WORKER,
                new ResultRef(null, ProductionStage.RESEARCH, "e".repeat(64), 21L), WHAT_IF, List.of());
        Validation validation = new ScriptReview().review(scriptInput, script);
        var codes = new ArrayList<>(blocks(validation));
        codes.removeIf(code -> code.equals("DURATION_UNSUITABLE"));
        return codes;
    }

    private static Script script(List<Segment> segments) {
        return new Script("en", segments, List.of("s1"), SpeechTiming.estimateMs(segments), SpeechTiming.RULE_VERSION,
                "NOVA lives through a world where ice sinks; the payoff shows why floating ice matters.");
    }
}
