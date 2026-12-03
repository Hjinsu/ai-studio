package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aistudio.audit.AuditService.Actor;
import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.MediaEffectPort;
import com.aistudio.production.contract.MediaStageWork;
import com.aistudio.production.contract.MediaStageWork.Outcome;
import com.aistudio.production.contract.ProductionCostPort;
import com.aistudio.production.contract.ProductionCostPort.Disposition;
import com.aistudio.production.contract.ProductionCostPort.EffectResult;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionMediaSupplier;
import com.aistudio.production.contract.ProductionMediaSupplier.Output;
import com.aistudio.production.contract.RealMediaEffectPort;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.media.provider.ApprovedSku;
import com.aistudio.production.media.provider.MediaSuppliers;
import com.aistudio.production.media.provider.ProviderHttp;

/** Paid item orchestration over the real adapters, with port fakes that follow the shared permit semantics. */
class RealPaidItemsTest {
    static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");
    static final ApprovedSku.Rights RIGHTS = new ApprovedSku.Rights("terms", "ref", "op",
            Instant.parse("2026-11-28T00:00:00Z"), "");
    static final StepOwner OWNER = new StepOwner(7, 70, "worker", 3);

    static ApprovedSku tts(boolean reconciled) {
        return new ApprovedSku(true, "gemini", "gemini-3.8-flash-tts", Output.NARRATION, "gemini-3.8-flash-tts",
                "g-2026-11", "USD", Map.of(ApprovedSku.Unit.INPUT_TOKEN_PER_MILLION, new BigDecimal("0.5"),
                        ApprovedSku.Unit.OUTPUT_TOKEN_PER_MILLION, new BigDecimal("9")),
                Instant.parse("2026-12-30T10:00:00Z"), true, reconciled, RIGHTS, null);
    }

    /** Fake shared port: one submit per execute, recover only polls/retrieves, receipts are recorded. */
    static final class Port implements RealMediaEffectPort, MediaEffectPort {
        final List<String> calls = new ArrayList<>();
        final List<Long> applied = new ArrayList<>();
        ProductionMediaSupplier.Quote lastQuote;

        @Override
        public EffectResult executeReal(Item item, ProductionMediaSupplier.Quote quote, ProductionMediaSupplier supplier) {
            calls.add("execute:" + item.itemId());
            lastQuote = quote;
            var input = canonical;
            var submission = supplier.submit(new ProductionMediaSupplier.Permit(100 + item.itemId(), "k",
                    CanonicalJson.sha256Hex(input), quote), input);
            if (submission instanceof ProductionMediaSupplier.Completed completed) {
                boolean adopted = !completed.result().payloads().isEmpty();
                return new EffectResult(Disposition.RECEIPT, new ProductionCostPort.Receipt(100 + item.itemId(),
                        adopted ? ProductionCostPort.Outcome.RESULT_ADOPTED : ProductionCostPort.Outcome.EXECUTED_FAILED,
                        null, null, 1L));
            }
            return new EffectResult(Disposition.RECOVERY_REQUIRED, null);
        }

        EffectResult recovered = new EffectResult(Disposition.RECOVERY_REQUIRED, null);

        @Override
        public EffectResult recoverReal(Item item, ProductionMediaSupplier supplier) {
            calls.add("recover:" + item.itemId());
            return recovered;
        }

        @Override
        public void attachKnownJob(long operationId, ProductionMediaSupplier.JobId job, String evidenceSha256, Actor actor) {}

        @Override
        public EffectResult execute(Item item, BigDecimal maximumKrw, FakeProvider provider) {
            throw new UnsupportedOperationException();
        }

        @Override
        public EffectResult recover(Item item) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void apply(Item item, long operationId) {
            applied.add(operationId);
        }

        String canonical;
    }

    static String narrationInput(ApprovedSku sku) {
        var profile = new RealMediaProfile(1, 5, "ko-KR", "Puck", "CINEMATIC_COMEDY", false, "g-2026-11",
                RealMediaProfile.ExecutionMode.USER_FILE_WORKER, List.of(sku.sku()));
        var script = new ProductionPlanning.Script("ko-KR", List.of(
                new ProductionPlanning.Segment("seg-1", "우주에서 커피를 쏟으면?", List.of()),
                new ProductionPlanning.Segment("seg-2", "아무 데도 안 떨어집니다.", List.of())),
                List.of("seg-1"), 45_000, "v1", "comedy");
        var item = RealItemInputs.narration(profile, sku, script);
        assertThat(item.targetKey()).isEqualTo("narration");
        return item.input().json();
    }

    static String interaction(byte[] wav) {
        return "{\"status\":\"completed\",\"usage\":{\"total_input_tokens\":90,\"total_output_tokens\":1100},"
                + "\"steps\":[{\"content\":[{\"type\":\"audio\",\"mime_type\":\"audio/wav\",\"data\":\""
                + Base64.getEncoder().encodeToString(wav) + "\"}]}]}";
    }

    MediaSuppliers registry(ApprovedSku sku, ProviderHttp http) {
        return new MediaSuppliers(List.of(sku), http, () -> "test-gemini-key-0123456789", () -> null,
                ProductTestKit.JSON, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    RealPaidItems.Shaping shaping(MediaStageWork.Item item) {
        return new RealPaidItems.Shaping(List.of(Map.entry("seg-1", "우주에서 커피를 쏟으면?"),
                Map.entry("seg-2", "아무 데도 안 떨어집니다.")), 0, null);
    }

    @Test
    void verifiedNarrationIsSentOnceAndAdoptedAsAFullBundle() {
        var sku = tts(true);
        String input = narrationInput(sku);
        List<ProviderHttp.Call> sent = new ArrayList<>();
        ProviderHttp http = call -> {
            sent.add(call);
            return new ProviderHttp.Reply(200, "application/json",
                    interaction(RealBundlesTest.narrationWav()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        };
        var port = new Port();
        port.canonical = input;
        var runner = new RealPaidItems(port, port, registry(sku, http), ProductTestKit.JSON);
        var item = new MediaStageWork.Item(1, 1, input, CanonicalJson.sha256Hex(input), "PENDING", null);
        var result = runner.run(OWNER, List.of(item), null, this::shaping, () -> false, () -> null);
        assertThat(result.outcome()).as(result.code()).isEqualTo(Outcome.APPLIED);
        assertThat(sent).hasSize(1);
        assertThat(port.calls).containsExactly("execute:1");
        assertThat(port.applied).containsExactly(101L);
        assertThat(port.lastQuote.sku()).isEqualTo("gemini-3.8-flash-tts");
        assertThat(port.lastQuote.currency()).isEqualTo("USD");
    }

    @Test
    void unreconciledSupplierIsBlockedBeforeAnyReservation() {
        var sku = tts(false);
        String input = narrationInput(sku);
        var port = new Port();
        ProviderHttp http = call -> {
            throw new AssertionError("must not send");
        };
        var runner = new RealPaidItems(port, port, registry(sku, http), ProductTestKit.JSON);
        var item = new MediaStageWork.Item(1, 1, input, CanonicalJson.sha256Hex(input), "PENDING", null);
        var result = runner.run(OWNER, List.of(item), null, this::shaping, () -> false, () -> null);
        assertThat(result.outcome()).isEqualTo(Outcome.BLOCKED);
        assertThat(result.code()).isEqualTo("PROVIDER_BILLING_UNRECONCILED");
        assertThat(port.calls).isEmpty();
    }

    @Test
    void itemWithAnOperationIsOnlyRecoveredAndAppliedItemsAreSkipped() {
        var sku = tts(true);
        String input = narrationInput(sku);
        var port = new Port();
        ProviderHttp http = call -> {
            throw new AssertionError("recovery never submits");
        };
        var runner = new RealPaidItems(port, port, registry(sku, http), ProductTestKit.JSON);
        var done = new MediaStageWork.Item(1, 1, input, CanonicalJson.sha256Hex(input), "APPLIED", 11L);
        var started = new MediaStageWork.Item(2, 2, input, CanonicalJson.sha256Hex(input), "PROVEN", 12L);
        var result = runner.run(OWNER, List.of(done, started), null, this::shaping, () -> false, () -> null);
        assertThat(result.outcome()).isEqualTo(Outcome.RECOVERY_REQUIRED);
        assertThat(port.calls).containsExactly("recover:2");
    }

    /** AP-R02: an item frozen before a restart but never reserved waits on the sound check; nothing is quoted or sent. */
    @Test
    void anUnsentFrozenItemWaitsOnTheDispatchCheckWithoutReservingOrSending() {
        var sku = tts(true);
        String input = narrationInput(sku);
        var port = new Port();
        var runner = new RealPaidItems(port, port, registry(sku, call -> {
            throw new AssertionError("must not send");
        }), ProductTestKit.JSON);
        var frozen = new MediaStageWork.Item(1, 1, input, CanonicalJson.sha256Hex(input), "PENDING", null);
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        var result = runner.run(OWNER, List.of(frozen), null, this::shaping, () -> false, () -> {
            checks.incrementAndGet();
            return "MEDIA_AUDIO_INTEGRITY";
        });
        assertThat(result.outcome()).isEqualTo(Outcome.RECOVERY_REQUIRED);
        assertThat(result.code()).isEqualTo("MEDIA_AUDIO_INTEGRITY");
        assertThat(port.calls).isEmpty(); // no executeReal: no reservation, no permit, no supplier call
        assertThat(checks).hasValue(1);
    }

    /**
     * AP-R02 mixed stage: an accepted item is still recovered and settled; the check stops only the first new
     * dispatch, and is asked once per run.
     */
    @Test
    void acceptedItemsSettleWhileTheDispatchCheckHoldsOnlyNewItems() {
        var sku = tts(true);
        String input = narrationInput(sku);
        var port = new Port();
        port.recovered = new EffectResult(Disposition.RECEIPT, new ProductionCostPort.Receipt(12,
                ProductionCostPort.Outcome.RESULT_ADOPTED, null, null, 1L));
        var runner = new RealPaidItems(port, port, registry(sku, call -> {
            throw new AssertionError("must not send");
        }), ProductTestKit.JSON);
        var sha = CanonicalJson.sha256Hex(input);
        var accepted = new MediaStageWork.Item(2, 1, input, sha, "PROVEN", 12L);
        var unsent = new MediaStageWork.Item(3, 2, input, sha, "PENDING", null);
        var later = new MediaStageWork.Item(4, 3, input, sha, "PENDING", null);
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        var result = runner.run(OWNER, List.of(accepted, unsent, later), null, this::shaping, () -> false, () -> {
            checks.incrementAndGet();
            return "MEDIA_AUDIO_CRITICAL_MISSING";
        });
        assertThat(result.outcome()).isEqualTo(Outcome.RECOVERY_REQUIRED);
        assertThat(result.code()).isEqualTo("MEDIA_AUDIO_CRITICAL_MISSING");
        assertThat(port.calls).containsExactly("recover:2");
        assertThat(port.applied).containsExactly(12L);
        assertThat(checks).hasValue(1);

        // only sent items: the check is never asked, so recovery never depends on the current library
        var onlySent = new Port();
        var runner2 = new RealPaidItems(onlySent, onlySent, registry(sku, call -> {
            throw new AssertionError("recovery never submits");
        }), ProductTestKit.JSON);
        runner2.run(OWNER, List.of(accepted), null, this::shaping, () -> false, () -> {
            throw new AssertionError("a sent item is not held by the sound check");
        });
        assertThat(onlySent.calls).containsExactly("recover:2");
    }

    @Test
    void cancelledRequestDoesNotStartANewItem() {
        var sku = tts(true);
        String input = narrationInput(sku);
        var port = new Port();
        var runner = new RealPaidItems(port, port, registry(sku, call -> {
            throw new AssertionError();
        }), ProductTestKit.JSON);
        var item = new MediaStageWork.Item(1, 1, input, CanonicalJson.sha256Hex(input), "PENDING", null);
        assertThat(runner.run(OWNER, List.of(item), null, this::shaping, () -> true, () -> null).outcome()).isEqualTo(Outcome.RETRY);
        assertThat(port.calls).isEmpty();
    }
}
