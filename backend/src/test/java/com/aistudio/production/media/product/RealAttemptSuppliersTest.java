package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aistudio.budget.ExchangeRateService;
import com.aistudio.production.contract.MediaStageWork.Context;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionMediaSupplier.Output;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionPlanning.Segment;
import com.aistudio.production.contract.ProductionSpec.Shot;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.cost.EffectAttemptService;
import com.aistudio.production.cost.EffectAttemptService.Observation;
import com.aistudio.production.media.provider.ApprovedSku;
import com.aistudio.production.media.provider.ApprovedSku.Unit;
import com.aistudio.production.media.provider.MediaSuppliers;
import com.aistudio.production.media.provider.ProviderHttp;
import com.aistudio.production.media.provider.ProviderInputs;
import com.aistudio.channel.AnimationProfile;

import tools.jackson.databind.json.JsonMapper;

class RealAttemptSuppliersTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final String NARRATION = "What if Earth's gravity doubled? Even standing up would feel different.";
    private static final Script SCRIPT = new Script("en-US", List.of(new Segment("s1", NARRATION, List.of())),
            List.of("s1"), 5000, "example", "A gravity thought experiment");

    @Test
    void quotesTheFrozenScriptAndShapesMockTtsAudioIntoMeasuredAlignment() throws Exception {
        var calls = new ArrayList<ProviderHttp.Call>();
        byte[] wav = new Wav(24_000, 1, new short[48_000]).encode();
        String response = JSON.writeValueAsString(Map.of("status", "completed",
                "usage", Map.of("total_input_tokens", 11, "total_output_tokens", 50),
                "steps", List.of(Map.of("content", List.of(Map.of("type", "audio", "mime_type", "audio/wav",
                        "data", Base64.getEncoder().encodeToString(wav)))))));
        var provider = provider(calls, response, true);
        var ctx = context(ProductionStage.TTS);
        var prepared = provider.prepareNarration(ctx, SCRIPT);
        assertThat(calls).isEmpty();
        var output = (Observation.Produced) provider.narrate(new AttemptMediaWork.Job(41, 7, ctx), SCRIPT,
                PlanningJson.encode(SCRIPT).hash(), prepared);
        assertThat(output.payloads()).extracting(p -> p.role())
                .containsExactly(Role.SOURCE_AUDIO, Role.PCM_AUDIO, Role.ALIGNMENT);
        try (var content = output.payloads().getLast().content().open()) {
            var alignment = JSON.readTree(content);
            assertThat(alignment.path("sampleCount").asLong()).isEqualTo(96_000);
            assertThat(alignment.path("segments").get(0).path("segmentId").asString()).isEqualTo("s1");
        }
        assertThat(output.amount()).isLessThan(prepared.quote().maximumAmount());
        assertThat(calls).singleElement().satisfies(call -> {
            var body = JSON.readTree(call.body());
            assertThat(body.path("input").get(0).path("content").get(0).path("text").asString()).isEqualTo(NARRATION);
            assertThat(body.path("generation_config").path("speech_config").get(0).path("voice").asString())
                    .isEqualTo("Puck");
        });
    }

    @Test
    void startsWanWithTheVerifiedAcceptedImageAndNoAudio() {
        var calls = new ArrayList<ProviderHttp.Call>();
        String response = """
                {"request_id":"test-job","status_url":"https://queue.fal.run/wan/v2.6/requests/test-job/status",
                 "response_url":"https://queue.fal.run/wan/v2.6/requests/test-job"}
                """;
        var provider = provider(calls, response, true);
        var ctx = context(ProductionStage.IMAGE);
        byte[] image = { (byte) 137, 80, 78, 71, 13, 10, 26, 10 };
        String motion = "Locked shot as NOVA bends under the doubled weight.";
        var shot = new Shot("shot-1", List.of("s1"), "NOVA stands on Earth.", motion, List.of(), List.of(), 0);
        var prepared = provider.prepareVideo(ctx, shot, image, 5);
        assertThat(calls).isEmpty();
        assertThat(prepared.quote().maximumAmount()).isEqualByComparingTo("0.25");
        assertThat(provider.clip(new AttemptMediaWork.Job(42, 8, ctx), prepared))
                .isInstanceOf(Observation.Accepted.class);
        assertThat(calls).singleElement().satisfies(call -> {
            var body = JSON.readTree(call.body());
            assertThat(body.path("prompt").asString()).isEqualTo(motion);
            assertThat(body.path("image_url").asString()).endsWith(Base64.getEncoder().encodeToString(image));
            assertThat(body.path("duration").asString()).isEqualTo("5");
            assertThat(body.path("generate_audio").asBoolean(true)).isFalse();
        });
    }

    @Test
    void blocksBeforeUsingTheTransportWithoutVisionApprovalOrDispatchPermission() {
        var calls = new ArrayList<ProviderHttp.Call>();
        var provider = provider(calls, "{}", false);
        var context = context(ProductionStage.TTS);
        assertThatThrownBy(() -> provider.requireVision(context)).isInstanceOfSatisfying(MediaFailure.class,
                failure -> assertThat(failure.code()).isEqualTo(RealAttemptSuppliers.VISION_UNAPPROVED));
        assertThatThrownBy(() -> provider.prepareNarration(context, SCRIPT)).isInstanceOfSatisfying(MediaFailure.class,
                failure -> assertThat(failure.code()).isEqualTo("MEDIA_REAL_DISPATCH_DISABLED"));
        assertThat(calls).isEmpty();
    }

    @Test
    void rejectsQuickTimeEvenWhenTheSharedDemuxerListsMp4() {
        var header = java.nio.ByteBuffer.allocate(16).putInt(16).putInt(0x66747970);
        assertThat(AttemptBundles.mp4Brand(header.putInt(8, 0x71742020).array())).isFalse();
        assertThat(AttemptBundles.mp4Brand(header.putInt(8, 0x69736f6d).array())).isTrue();
    }

    @Test
    void frozenPantomimePromptsAndBoundsReachFalWithoutNarration() throws Exception {
        var raw = JSON.readTree(java.nio.file.Files.readString(
                java.nio.file.Path.of("../docs/v2/channel-presets/ifnova-2d-prompts.json")));
        var settings = new AnimationProfile("PANTOMIME", "SHORTS", 1280, 720, 30, 5,
                ProviderInputs.KLEIN_TEXT, ProviderInputs.LONGCAT, List.of(),
                new AnimationProfile.Character("NOVA", "NOVA 2D", "1", raw.path("character").path("prompt").asString()),
                JSON.treeToValue(raw.path("channel"), AnimationProfile.Prompts.class));
        var frozen = PlanningJson.encode(JSON.readValue(context(ProductionStage.IMAGE).profileJson(),
                RealMediaProfile.class).withAnimation(settings));
        var ctx = new Context(new StepOwner(1, 1, "test", 1), 1, 1, 1, 1, 1, ProductionStage.IMAGE,
                frozen.json(), frozen.hash(), List.of(), () -> false, false);
        var calls = new ArrayList<ProviderHttp.Call>();
        var provider = provider(calls, "{}", true);
        var robot = new com.aistudio.production.contract.ProductionSpec.Character("NOVA", "1",
                com.aistudio.production.contract.ProductionSpec.View.FRONT, "stands", "waves");
        var shot = new Shot("shot-1", List.of("e1"), "Raised arm", "Waves", List.of(robot), List.of(), 0);
        var other = new com.aistudio.production.contract.ProductionSpec.Character("NOVA", "2",
                robot.view(), "stands", "waves");
        assertThat(settings.prompt(new Shot("other", List.of("e2"), "Arm", "Waves", List.of(other),
                List.of(), 0), true)).doesNotContain(settings.character().prompt());
        var image = provider.prepareImage(ctx, shot, List.of());
        var clip = provider.prepareVideo(ctx, shot, new byte[]{(byte) 137, 80, 78, 71, 13, 10, 26, 10}, 5);
        assertThat(image.quote().maximumAmount()).isEqualByComparingTo("0.01");
        assertThat(clip.quote().maximumAmount()).isEqualByComparingTo("0.06");
        for (var prepared : List.of(image, clip)) {
            provider.clip(new AttemptMediaWork.Job(42 + calls.size(), 8, ctx), prepared);
        }
        assertThat(calls).hasSize(2);
        assertThat(JSON.readTree(calls.getFirst().body()).path("prompt").asString()).isEqualTo(
                String.join("\n", settings.channel().common(), settings.channel().image(),
                        settings.character().prompt(), shot.imagePrompt()));
        assertThat(JSON.readTree(calls.getLast().body()).path("prompt").asString()).isEqualTo(
                String.join("\n", settings.channel().common(), settings.channel().video(),
                        settings.character().prompt(), shot.videoPrompt()));
    }

    private static Context context(ProductionStage stage) {
        var profile = new RealMediaProfile(1, 1, "en-US", "Puck", "CINEMATIC_COMEDY", false, "test-price",
                RealMediaProfile.ExecutionMode.USER_FILE_WORKER,
                List.of(RealAttemptSuppliers.NARRATION, RealAttemptSuppliers.VIDEO), null, null, null, null,
                RealMediaProfile.SupplierMode.REAL);
        var frozen = PlanningJson.encode(profile);
        return new Context(new StepOwner(1, 1, "test", 1), 1, 1, 1, 1, 1, stage,
                frozen.json(), frozen.hash(), List.of(), () -> false, false);
    }

    @Test
    void estimatesTheNarrationAndOneMinimumImageAndClipPerShotWithoutTransport() {
        var calls = new ArrayList<ProviderHttp.Call>();
        var suppliers = suppliers(calls, "{}");
        var rates = mock(ExchangeRateService.class);
        when(rates.productionMaximumKrw(org.mockito.ArgumentMatchers.eq("USD"), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> invocation.<BigDecimal>getArgument(1).multiply(new BigDecimal("1851.3")));
        var media = new RealMediaWork(null, null, suppliers, null, JSON, null, null, null, null, rates,
                null, null, "");
        var profile = JSON.readValue(context(ProductionStage.SCENES).profileJson(), RealMediaProfile.class);
        var shot = new Shot("shot-1", List.of("s1"), "Earth in daylight", "Focus on Earth", List.of(), List.of(), 0);
        var scene = new com.aistudio.production.contract.ProductionSpec.Scene("scene-1", "Opening", List.of("s1"), List.of(shot));
        var spec = new com.aistudio.production.contract.ProductionSpec("test", "neutral", List.of(scene),
                List.of(), List.of(), null, List.of());
        var tts = suppliers.sku("gemini", RealAttemptSuppliers.NARRATION).orElseThrow();
        var item = RealItemInputs.narration(profile, tts, SCRIPT);
        var quote = com.aistudio.production.media.provider.ProviderInputs.quote(tts,
                JSON.readValue(item.input().json(), com.aistudio.production.media.provider.ProviderInputs.Narration.class), NOW);
        assertThat(media.minimumAttemptKrw(profile, SCRIPT, spec, NOW)).hasValueSatisfying(krw ->
                assertThat(krw).isEqualByComparingTo(quote.maximumAmount().add(new BigDecimal("0.33"))
                        .multiply(new BigDecimal("1851.3"))));
        assertThat(calls).isEmpty();
    }

    @Test
    void requotesScenesUsingTheCurrentUnitPriceAndExchangeRate() {
        var calls = new ArrayList<ProviderHttp.Call>();
        var suppliers = org.mockito.Mockito.spy(suppliers(calls, "{}"));
        var rates = mock(ExchangeRateService.class);
        var exchangeRate = new java.util.concurrent.atomic.AtomicReference<>(new BigDecimal("1000"));
        when(rates.productionMaximumKrw(org.mockito.ArgumentMatchers.eq("USD"), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> call.<BigDecimal>getArgument(1).multiply(exchangeRate.get()));
        var media = new RealMediaWork(null, null, suppliers, null, JSON, null, null, null, null, rates,
                null, null, "");
        var profile = JSON.readValue(context(ProductionStage.SCENES).profileJson(), RealMediaProfile.class);
        var shot = new Shot("shot-1", List.of("s1"), "Earth", "Earth turns", List.of(), List.of(), 0);
        var scene = new com.aistudio.production.contract.ProductionSpec.Scene("scene-1", "Opening", List.of("s1"), List.of(shot));
        var spec = new com.aistudio.production.contract.ProductionSpec("test", "neutral", List.of(scene),
                List.of(), List.of(), null, List.of());
        var original = media.minimumAttemptKrw(profile, SCRIPT, spec, NOW).orElseThrow();
        var wan = suppliers.sku("fal", RealAttemptSuppliers.VIDEO).orElseThrow();
        var increased = new ApprovedSku(true, wan.namespace(), wan.sku(), wan.output(), wan.endpoint(), "test-new-price",
                wan.currency(), Map.of(Unit.SECOND, new BigDecimal("0.08")), wan.validUntil(), true, true, wan.rights(),
                wan.queueAppPath());
        org.mockito.Mockito.doReturn(java.util.Optional.of(increased)).when(suppliers).sku("fal", RealAttemptSuppliers.VIDEO);
        assertThat(media.minimumAttemptKrw(profile, SCRIPT, spec, NOW).orElseThrow())
                .isEqualByComparingTo(original.add(new BigDecimal("150")));
        exchangeRate.set(new BigDecimal("2000"));
        assertThat(media.minimumAttemptKrw(profile, SCRIPT, spec, NOW).orElseThrow())
                .isEqualByComparingTo(original.add(new BigDecimal("150")).multiply(BigDecimal.TWO));
        assertThat(media.minimumAttemptKrw(profile, SCRIPT, spec, wan.validUntil())).isEmpty();
        assertThat(calls).isEmpty();
    }

    private static MediaSuppliers suppliers(List<ProviderHttp.Call> calls, String response) {
        var rights = new ApprovedSku.Rights("test", "test", "test", NOW, "test");
        var tts = new ApprovedSku(true, "gemini", RealAttemptSuppliers.NARRATION, Output.NARRATION,
                RealAttemptSuppliers.NARRATION, "test-price", "USD",
                Map.of(Unit.INPUT_TOKEN_PER_MILLION, new BigDecimal("0.50"),
                        Unit.OUTPUT_TOKEN_PER_MILLION, new BigDecimal("9.00")),
                NOW.plusSeconds(60), true, true, rights, null);
        var wan = new ApprovedSku(true, "fal", RealAttemptSuppliers.VIDEO, Output.IMAGE_TO_VIDEO,
                RealAttemptSuppliers.VIDEO, "test-price", "USD", Map.of(Unit.SECOND, new BigDecimal("0.05")),
                NOW.plusSeconds(60), true, true, rights, "wan/v2.6");
        String textId = com.aistudio.production.media.provider.ProviderInputs.NANO_BANANA_TEXT;
        var image = new ApprovedSku(true, "fal", textId, Output.IMAGE, textId, "test-price", "USD",
                Map.of(Unit.IMAGE, new BigDecimal("0.08")), NOW.plusSeconds(60), true, true, rights, textId);
        var klein = new ApprovedSku(true, "fal", ProviderInputs.KLEIN_TEXT, Output.IMAGE, ProviderInputs.KLEIN_TEXT,
                "test-price", "USD", Map.of(Unit.IMAGE, new BigDecimal("0.01")), NOW.plusSeconds(60), true, true,
                rights, "blackforestlabs/flux-3", null, new ApprovedSku.GenerationBounds(10000,
                        Map.of("1280x720", new BigDecimal("0.01")), Map.of()));
        var longCat = new ApprovedSku(true, "fal", ProviderInputs.LONGCAT, Output.IMAGE_TO_VIDEO, ProviderInputs.LONGCAT,
                "test-price", "USD", Map.of(Unit.SECOND, new BigDecimal("0.01")), NOW.plusSeconds(60), true, true,
                rights, "fal-ai/longcat-video", null, new ApprovedSku.GenerationBounds(10000, Map.of(), Map.of(150, 180)));
        return new MediaSuppliers(List.of(tts, wan, image, klein, longCat), call -> {
            calls.add(call);
            return new ProviderHttp.Reply(200, "application/json", response.getBytes(StandardCharsets.UTF_8));
        }, () -> "mock-key-for-gemini-http-only", () -> "mock-id:mock-secret", JSON, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static RealAttemptSuppliers provider(List<ProviderHttp.Call> calls, String response, boolean enabled) {
        var stage = mock(StageSupport.class);
        when(stage.json()).thenReturn(JSON);
        return new RealAttemptSuppliers(suppliers(calls, response), mock(ExchangeRateService.class), mock(EffectAttemptService.class),
                mock(AttemptMedia.class), stage, enabled);
    }
}
