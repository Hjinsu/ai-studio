package com.aistudio.production.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;

import com.aistudio.production.content.GuidancePacks;
import com.aistudio.production.contract.ProductionDiscovery.Block;
import com.aistudio.production.contract.ProductionDiscovery.Candidate;
import com.aistudio.production.contract.ProductionDiscovery.Claim;
import com.aistudio.production.contract.ProductionDiscovery.EvaluatedCandidate;
import com.aistudio.production.contract.ProductionDiscovery.EvidencePlan;
import com.aistudio.production.contract.ProductionDiscovery.Input;
import com.aistudio.production.contract.ProductionDiscovery.Response;

import tools.jackson.databind.json.JsonMapper;

/**
 * V2-05C-WHATIF: the eight candidates Claude returned for request #2 (L1 single trial, 2026-12-08) and the same
 * candidates under the ifnova-expert-prompts-3 output contract. The original file is kept byte for byte; the
 * evaluator, its blocks and its scores are unchanged.
 */
class WhatIfDiscoveryRegressionTest {
    /**
     * SHA-256 of the handoff file {@code 02-discovery-request2/candidates-response-raw.json} with its CRLF line ends
     * normalized to LF, as the repository stores text. The handoff bytes themselves hash to
     * {@code 5c6ee15864df2040c65a12af9b8423dc449f9cc8a2a737f6a80e5961288805e6}; the content is otherwise identical.
     */
    static final String ORIGINAL_SHA = "951ec0bbe76a8aa40b42a2c583853eaa27dfefcce482889fc6bb54e6061c6214";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** The discovery input of request #2 as frozen in its exchange request. */
    private static final Input INPUT = new Input(2, 1, "en-US", 8, 40, 60, null, null, List.of(),
            DiscoveryRules.RULES_VERSION);

    private final RuleBasedDiscoveryEvaluator evaluator = new RuleBasedDiscoveryEvaluator();

    @Test
    void theRealFailureIsReproducedFromTheOriginalCandidates() throws IOException {
        String raw = read("candidates-original.json");
        assertThat(GuidancePacks.sha256(raw)).isEqualTo(ORIGINAL_SHA);
        Response original = JSON.readValue(raw, Response.class);
        DiscoveryResponseValidator.validate(INPUT, original);

        List<EvaluatedCandidate> evaluated = evaluator.evaluate(INPUT, original, List.of());
        assertThat(evaluated).hasSize(8).allSatisfy(candidate -> {
            assertThat(candidate.candidate().assertions()).isNotEmpty()
                    .allSatisfy(claim -> assertThat(claim.evidenceId()).isNull());
            assertThat(candidate.blockCodes()).containsExactly(Block.UNSUPPORTED_ASSERTION);
            assertThat(candidate.eligible()).isFalse();
        });
        // High scores do not lift a required block: DISCOVERY_NO_ELIGIBLE.
        assertThat(evaluated).extracting(EvaluatedCandidate::totalScore).allSatisfy(total -> assertThat(total)
                .isGreaterThanOrEqualTo(85));
        assertThat(DiscoverySelections.best(evaluated)).isEmpty();
    }

    @Test
    void theSameIdeasUnderTheNewContractAreEligibleAndOneIsSelected() throws IOException {
        Response original = JSON.readValue(read("candidates-original.json"), Response.class);
        Response corrected = JSON.readValue(read("candidates-whatif-v3.json"), Response.class);
        DiscoveryResponseValidator.validate(INPUT, corrected);

        for (int i = 0; i < 8; i++) {
            Candidate before = original.candidates().get(i);
            Candidate after = corrected.candidates().get(i);
            // Only what the contract changes: no assertions, premise-framed angle, facts moved to research questions.
            assertThat(after.assertions()).isEmpty();
            assertThat(after.title()).isEqualTo(before.title());
            assertThat(after.centralQuestion()).isEqualTo(before.centralQuestion());
            assertThat(after.outline()).isEqualTo(before.outline());
            assertThat(after.evidencePlan()).startsWith(before.evidencePlan().toArray(EvidencePlan[]::new));
            assertThat(after.angle()).startsWith("Suppose ").doesNotContainIgnoringCase("known fact")
                    .doesNotContain("Assumption:", "Prediction:");
        }
        List<EvaluatedCandidate> evaluated = evaluator.evaluate(INPUT, corrected, List.of());
        assertThat(evaluated).allSatisfy(candidate -> assertThat(candidate.blockCodes()).isEmpty());
        assertThat(DiscoverySelections.best(evaluated)).isPresent();
    }

    @Test
    void anImpossiblePremiseWithoutAnyStudyOfItCanBeSelected() throws IOException {
        Response corrected = JSON.readValue(read("candidates-whatif-v3.json"), Response.class);
        Candidate ice = corrected.candidates().get(1);
        assertThat(ice.title()).isEqualTo("What If Ice Sank?");
        Candidate gravity = new Candidate("Gravity points up for NOVA alone",
                "What if gravity pulled NOVA upward while everything else stayed put?",
                "NOVA Falls Up", "Suppose gravity reversed for NOVA alone. Most people expect floating like an "
                        + "astronaut; Newton's laws suggest NOVA would accelerate upward and hit the ceiling while "
                        + "its cup stays on the table.",
                List.of("NOVA steps off a stool and drops upward onto the ceiling",
                        "A diagram compares the forces on NOVA and on its cup",
                        "NOVA tries to pour a drink and the water stays below while NOVA stays above"),
                List.of(new EvidencePlan("TEXTBOOK", "How does Newton's second law relate force, mass and "
                        + "acceleration for a falling body?"),
                        new EvidencePlan("UNIVERSITY_EXPLAINER", "What sets the acceleration of free fall near the "
                                + "surface of the Earth?")),
                List.of(), ice.suggestedScores(), "An impossible premise whose consequences follow from real laws.");
        List<EvaluatedCandidate> evaluated = evaluator.evaluate(INPUT, DiscoveryFixtures.response(8, ice, gravity),
                List.of());
        assertThat(evaluated.get(0).eligible()).isTrue();
        assertThat(evaluated.get(1).eligible()).isTrue();
    }

    @Test
    void claimsDefinitiveWordingAndInventedSourcesAreStillBlocked() throws IOException {
        Candidate ice = JSON.readValue(read("candidates-whatif-v3.json"), Response.class).candidates().get(1);
        List<Candidate> unsafe = List.of(
                change(ice, c -> with(c, c.angle(), c.evidencePlan(), List.of(new Claim("Ice floats.", null)))),
                change(ice, c -> with(c, c.angle(), c.evidencePlan(), List.of(new Claim("Ice floats.", "ev-1")))),
                change(ice, c -> with(c, "Known fact: ice floats. " + c.angle(), c.evidencePlan(), List.of())),
                change(ice, c -> with(c, "Studies show ice sinks in this world.", c.evidencePlan(), List.of())),
                change(ice, c -> with(c, "Suppose ice were denser; it would sink 9% faster.", c.evidencePlan(),
                        List.of())),
                change(ice, c -> with(c, c.angle(), plan(c, "What does doi:10.1000/ice say about density?"),
                        List.of())),
                change(ice, c -> with(c, c.angle(), plan(c, "What does the Journal of Ice report on lakes?"),
                        List.of())),
                change(ice, c -> with(c, c.angle(), plan(c, "Which verified source explains lake ice?"), List.of())),
                change(ice, c -> with(c, c.angle() + " See https://example.org/ice.", c.evidencePlan(), List.of())));
        for (Candidate candidate : unsafe) {
            var result = evaluator.evaluate(INPUT, DiscoveryFixtures.response(8, candidate), List.of()).get(0);
            assertThat(result.blockCodes()).as(candidate.angle() + " | " + candidate.evidencePlan())
                    .contains(Block.UNSUPPORTED_ASSERTION);
        }
    }

    private static Candidate change(Candidate candidate, UnaryOperator<Candidate> change) {
        return change.apply(candidate);
    }

    private static Candidate with(Candidate c, String angle, List<EvidencePlan> plan, List<Claim> claims) {
        return new Candidate(c.coreTopic(), c.centralQuestion(), c.title(), angle, c.outline(), plan, claims,
                c.suggestedScores(), c.rationale());
    }

    private static List<EvidencePlan> plan(Candidate c, String question) {
        var plan = new ArrayList<>(c.evidencePlan().subList(0, 1));
        plan.add(new EvidencePlan("TEXTBOOK", question));
        return plan;
    }

    static String read(String name) throws IOException {
        try (InputStream in = WhatIfDiscoveryRegressionTest.class.getResourceAsStream("/discovery/request2/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }
}
