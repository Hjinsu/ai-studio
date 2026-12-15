package com.aistudio.production.media.provider;

import static com.aistudio.production.media.provider.SupplierContractTest.CLOCK;
import static com.aistudio.production.media.provider.SupplierContractTest.FAL_KEY;
import static com.aistudio.production.media.provider.SupplierContractTest.FRAME;
import static com.aistudio.production.media.provider.SupplierContractTest.GEMINI_KEY;
import static com.aistudio.production.media.provider.SupplierContractTest.JSON;
import static com.aistudio.production.media.provider.SupplierContractTest.NOW;
import static com.aistudio.production.media.provider.SupplierContractTest.RIGHTS;
import static com.aistudio.production.media.provider.SupplierContractTest.accepted;
import static com.aistudio.production.media.provider.SupplierContractTest.interaction;
import static com.aistudio.production.media.provider.SupplierContractTest.narration;
import static com.aistudio.production.media.provider.SupplierContractTest.permit;
import static com.aistudio.production.media.provider.SupplierContractTest.wav;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionMediaSupplier;
import com.aistudio.production.contract.ProductionMediaSupplier.Accepted;
import com.aistudio.production.contract.ProductionMediaSupplier.Completed;
import com.aistudio.production.contract.ProductionMediaSupplier.Output;
import com.aistudio.production.media.provider.ApprovedSku.RiskAcceptance;
import com.aistudio.production.media.provider.ApprovedSku.Unit;
import com.aistudio.production.media.provider.SupplierContractTest.ScriptedHttp;

/**
 * V2-05 paid-operation policy: a recorded user risk acceptance lets the Gemini TTS SKU dispatch without a verified
 * maximum charge (the flag stays false and every other gate still applies), and image-to-video requests only the
 * supplier's accepted clip lengths, identically in the quote, the reservation and the payload.
 */
class PaidOperationPolicyTest {
    static final Instant PRICE_UNTIL = Instant.parse("2026-12-30T10:00:00Z");
    static final ProductionMediaSupplier.RiskScope SCOPE = new ProductionMediaSupplier.RiskScope(
            "gemini", "gemini-3.8-flash-tts", "gemini-3.8-flash-tts", "gemini-tts-2026-11", PRICE_UNTIL,
            ApprovedSku.GEMINI_TTS_RISK_SCOPE);
    static final RiskAcceptance ACCEPTED = new RiskAcceptance("operator", Instant.parse("2026-11-30T00:00:00Z"),
            Instant.parse("2026-12-20T00:00:00Z"), "DECISIONS.md#v2-05-tts-risk-acceptance", SCOPE);

    static ApprovedSku sku(String namespace, String id, Output output, Map<Unit, BigDecimal> prices, boolean verified,
            boolean reconciled, ApprovedSku.Rights rights, RiskAcceptance risk) {
        String price = output == Output.NARRATION ? "gemini-tts-2026-11" : "fal-2026-11";
        String app = switch (output) {
            case IMAGE -> "fal-ai/flux";
            case IMAGE_TO_VIDEO -> "wan/v2.6";
            default -> null;
        };
        return new ApprovedSku(true, namespace, id, output, id, price, "USD", prices, PRICE_UNTIL, verified,
                reconciled, rights, app, risk);
    }

    static ApprovedSku tts(RiskAcceptance risk) {
        return sku("gemini", "gemini-3.8-flash-tts", Output.NARRATION, Map.of(Unit.INPUT_TOKEN_PER_MILLION,
                new BigDecimal("0.50"), Unit.OUTPUT_TOKEN_PER_MILLION, new BigDecimal("9.00")), false, true, RIGHTS, risk);
    }

    static String blocker(ApprovedSku sku) {
        return sku.dispatchBlocker(NOW);
    }

    @Test
    void recordedRiskAcceptanceOpensOnlyTheGeminiTtsSkuWithItsFlagStillFalse() {
        var accepted = tts(ACCEPTED);
        assertThat(accepted.maximumChargeVerified()).isFalse();
        assertThat(blocker(accepted)).isNull();
        assertThat(accepted.dispatchesUnderRiskAcceptance()).isTrue();
        // without the acceptance the existing block stays
        assertThat(blocker(tts(null))).isEqualTo("PROVIDER_MAX_CHARGE_UNVERIFIED");
        // the same quote as a verified SKU: the reservation is not relaxed
        var verified = sku("gemini", "gemini-3.8-flash-tts", Output.NARRATION, tts(null).unitPrices(), true, true,
                RIGHTS, null);
        var quoted = new GeminiTtsSupplier(accepted, narration(), new ScriptedHttp(), () -> GEMINI_KEY, JSON, CLOCK).quote();
        var baseline = new GeminiTtsSupplier(verified, narration(), new ScriptedHttp(), () -> GEMINI_KEY, JSON, CLOCK).quote();
        assertThat(quoted.maximumAmount()).isEqualByComparingTo(baseline.maximumAmount());
        assertThat(verified.dispatchesUnderRiskAcceptance()).isFalse();
    }

    @Test
    void riskAcceptanceNeverSpreadsToAnotherSupplierOrModel() {
        var flux = sku("fal", "fal-ai/flux/schnell", Output.IMAGE, Map.of(Unit.MEGAPIXEL, new BigDecimal("0.003")),
                false, true, RIGHTS, ACCEPTED);
        var wan = sku("fal", "wan/v2.6/image-to-video/flash", Output.IMAGE_TO_VIDEO,
                Map.of(Unit.SECOND, new BigDecimal("0.05")), false, true, RIGHTS, ACCEPTED);
        var otherTts = sku("gemini", "gemini-3.8-flash-lite-tts", Output.NARRATION,
                tts(null).unitPrices(), false, true, RIGHTS, ACCEPTED);
        for (var other : new ApprovedSku[] {flux, wan, otherTts}) {
            assertThat(blocker(other)).as(other.sku()).isEqualTo("PROVIDER_RISK_ACCEPTANCE_OUT_OF_SCOPE");
        }
        assertThatThrownBy(() -> new FalQueueSupplier(flux, SupplierContractTest.image(720, 1280), new ScriptedHttp(),
                () -> FAL_KEY, JSON, CLOCK, sha -> null).quote())
                .isInstanceOfSatisfying(ProviderBlocked.class,
                        e -> assertThat(e.code()).isEqualTo("PROVIDER_RISK_ACCEPTANCE_OUT_OF_SCOPE"));
    }

    @Test
    void anAcceptanceOutsideItsWindowOrBeyondThePriceVersionIsInvalid() {
        var expired = new RiskAcceptance("operator", Instant.parse("2026-11-01T00:00:00Z"),
                Instant.parse("2026-11-30T00:00:00Z"), "ref", SCOPE);
        var future = new RiskAcceptance("operator", Instant.parse("2026-12-02T00:00:00Z"),
                Instant.parse("2026-12-20T00:00:00Z"), "ref", SCOPE);
        var beyondPrice = new RiskAcceptance("operator", Instant.parse("2026-11-30T00:00:00Z"),
                Instant.parse("2027-01-15T00:00:00Z"), "ref", SCOPE);
        var unsigned = new RiskAcceptance(" ", Instant.parse("2026-11-30T00:00:00Z"),
                Instant.parse("2026-12-20T00:00:00Z"), "ref", SCOPE);
        var noDecision = new RiskAcceptance("operator", Instant.parse("2026-11-30T00:00:00Z"),
                Instant.parse("2026-12-20T00:00:00Z"), null, SCOPE);
        for (var risk : new RiskAcceptance[] {expired, future, beyondPrice, unsigned, noDecision}) {
            assertThat(blocker(tts(risk))).as(risk.toString()).isEqualTo("PROVIDER_RISK_ACCEPTANCE_INVALID");
        }
    }

    @Test
    void everyOtherGateStillAppliesUnderAnAcceptance() {
        var expiredPrice = new ApprovedSku(true, "gemini", "gemini-3.8-flash-tts", Output.NARRATION,
                "gemini-3.8-flash-tts", "gemini-tts-2026-11", "USD", tts(null).unitPrices(),
                Instant.parse("2026-11-30T23:59:59Z"), false, true, RIGHTS, null, ACCEPTED);
        assertThat(blocker(expiredPrice)).isEqualTo("PROVIDER_PRICE_EXPIRED");
        assertThat(blocker(sku("gemini", "gemini-3.8-flash-tts", Output.NARRATION, tts(null).unitPrices(), false,
                false, RIGHTS, ACCEPTED))).isEqualTo("PROVIDER_BILLING_UNRECONCILED");
        assertThat(blocker(sku("gemini", "gemini-3.8-flash-tts", Output.NARRATION, tts(null).unitPrices(), false,
                true, null, ACCEPTED))).isEqualTo("PROVIDER_RIGHTS_UNVERIFIED");
        var disabled = new ApprovedSku(false, "gemini", "gemini-3.8-flash-tts", Output.NARRATION,
                "gemini-3.8-flash-tts", "gemini-tts-2026-11", "USD", tts(null).unitPrices(), PRICE_UNTIL, false, true, RIGHTS,
                null, ACCEPTED);
        assertThat(blocker(disabled)).isEqualTo("PROVIDER_DISABLED");
    }

    @Test
    void aSendUnderTheAcceptanceRecordsActualUsageAndTheDecision() {
        byte[] audio = wav(2400);
        var http = new ScriptedHttp().reply(200, interaction("completed", Base64.getEncoder().encodeToString(audio), 100, 697));
        var supplier = new GeminiTtsSupplier(tts(ACCEPTED), narration(), http, () -> GEMINI_KEY, JSON, CLOCK);
        var result = ((Completed) supplier.submit(permit(supplier.quote(), narration()), narration())).result();
        assertThat(http.calls).hasSize(1);
        // the actual billed usage is recorded, not the reservation
        assertThat(result.proof().amount()).isEqualByComparingTo("0.006323");
        assertThat(result.proof().evidenceReference())
                .contains("user risk accepted (DECISIONS.md#v2-05-tts-risk-acceptance)");
        var lineage = JSON.readTree(result.payloads().getFirst().lineageJson());
        assertThat(lineage.path("maximumCharge").asString()).isEqualTo("USER_RISK_ACCEPTED");
        assertThat(lineage.path("maximumChargeDecisionRef").asString()).isEqualTo("DECISIONS.md#v2-05-tts-risk-acceptance", SCOPE);
    }

    @Test
    void propertiesBindTheAcceptanceSeparatelyFromTheVerificationFlag() {
        var configured = new ProviderProperties.Sku(true, "gemini", "gemini-3.8-flash-tts", Output.NARRATION,
                "gemini-3.8-flash-tts", "gemini-tts-2026-11", "USD", tts(null).unitPrices(), PRICE_UNTIL, false, true,
                "terms", "ref", "operator", Instant.parse("2026-11-28T00:00:00Z"), "conditions", null, "operator",
                ACCEPTED.acceptedAt(), ACCEPTED.acceptedUntil(), ACCEPTED.decisionRef(), SCOPE, null).approved();
        assertThat(configured.maximumChargeVerified()).isFalse();
        assertThat(configured.maximumChargeRisk()).isEqualTo(ACCEPTED);
        assertThat(blocker(configured)).isNull();
        var plain = new ProviderProperties.Sku(true, "gemini", "gemini-3.8-flash-tts", Output.NARRATION,
                "gemini-3.8-flash-tts", "gemini-tts-2026-11", "USD", tts(null).unitPrices(), PRICE_UNTIL, false, true,
                "terms", "ref", "operator", Instant.parse("2026-11-28T00:00:00Z"), "conditions", null, null, null, null,
                null, null, null).approved();
        assertThat(plain.maximumChargeRisk()).isNull();
        assertThat(blocker(plain)).isEqualTo("PROVIDER_MAX_CHARGE_UNVERIFIED");
    }

    @Test
    void existingApprovalCannotBeAppliedToAnotherModelPriceVersionOrPriceWindow() {
        var base = tts(ACCEPTED);
        var redirected = new ApprovedSku(true, base.namespace(), base.sku(), base.output(), "another-model",
                base.priceVersion(), base.currency(), base.unitPrices(), base.validUntil(), false, true, RIGHTS,
                null, ACCEPTED);
        assertThat(blocker(redirected)).isEqualTo("PROVIDER_RISK_ACCEPTANCE_OUT_OF_SCOPE");
        for (var changed : List.of(
                new ApprovedSku(true, base.namespace(), base.sku(), base.output(), base.endpoint(),
                        "next-price", base.currency(), base.unitPrices(), base.validUntil(), false, true, RIGHTS, null, ACCEPTED),
                new ApprovedSku(true, base.namespace(), base.sku(), base.output(), base.endpoint(),
                        base.priceVersion(), base.currency(), base.unitPrices(), base.validUntil().plusSeconds(3600),
                        false, true, RIGHTS, null, ACCEPTED))) {
            assertThat(blocker(changed)).isEqualTo("PROVIDER_RISK_ACCEPTANCE_INVALID");
        }
        var transport = new ScriptedHttp();
        var supplier = new GeminiTtsSupplier(redirected, narration(), transport, () -> GEMINI_KEY, JSON, CLOCK);
        assertThatThrownBy(supplier::quote).isInstanceOf(ProviderBlocked.class);
        assertThat(transport.calls).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 429, 500, 200})
    void riskApprovalDoesNotTurnAnUnknownResponseIntoProof(int status) {
        var http = new ScriptedHttp().reply(status, "malformed");
        var supplier = new GeminiTtsSupplier(tts(ACCEPTED), narration(), http, () -> GEMINI_KEY, JSON, CLOCK);
        var quote = supplier.quote();
        assertThat(quote.validUntil()).isEqualTo(ACCEPTED.acceptedUntil());
        assertThat(supplier.submit(permit(quote, narration()), narration()))
                .isInstanceOf(ProductionMediaSupplier.Unknown.class);
        assertThat(http.calls).hasSize(1);
    }

    // ---------------------------------------------------------------- Wan clip length

    static String video(int seconds) {
        return PlanningJson.encode(new ProviderInputs.Video(1, "fal", "wan/v2.6/image-to-video/flash", "fal-2026-11",
                "s2", "Locked-off camera. The astronaut opens both hands.", "camera pan, zoom, text",
                SupplierChecks.sha256(FRAME), seconds, "720p")).json();
    }

    @ParameterizedTest
    @ValueSource(ints = {5, 10})
    void acceptedClipLengthIsQuotedReservedAndSentUnchanged(int seconds) {
        var http = new ScriptedHttp().reply(200, accepted("wan/v2.6", SupplierContractTest.JOB));
        var supplier = new FalQueueSupplier(SupplierContractTest.wan(), video(seconds), http, () -> FAL_KEY, JSON, CLOCK,
                sha -> FRAME);
        var quote = supplier.quote();
        // reserved at the full (non-silent) per-second price of the generated length
        assertThat(quote.maximumAmount()).isEqualByComparingTo(new BigDecimal("0.05").multiply(BigDecimal.valueOf(seconds)));
        assertThat(supplier.submit(permit(quote, video(seconds)), video(seconds))).isInstanceOf(Accepted.class);
        var body = JSON.readTree(http.calls.getFirst().body());
        assertThat(body.path("duration").asString()).isEqualTo(Integer.toString(seconds));
        assertThat(body.path("generate_audio").asBoolean(true)).isFalse();
        assertThat(ProviderInputs.VIDEO_SECONDS).containsExactly(5, 10);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 6, 7, 9})
    void anUnacceptedClipLengthIsBlockedBeforeReservationButStillBindsForRecovery(int seconds) {
        var http = new ScriptedHttp();
        var supplier = new FalQueueSupplier(SupplierContractTest.wan(), video(seconds), http, () -> FAL_KEY, JSON, CLOCK,
                sha -> FRAME);
        assertThatThrownBy(supplier::quote).isInstanceOfSatisfying(ProviderBlocked.class,
                e -> assertThat(e.code()).isEqualTo("PROVIDER_VIDEO_DURATION_UNSUPPORTED"));
        assertThat(http.calls).isEmpty();
        // an older frozen input still binds, so an already accepted job keeps its poll and settlement path
        assertThat(supplier.capability().output()).isEqualTo(Output.IMAGE_TO_VIDEO);
    }
}
