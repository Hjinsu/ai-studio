package com.aistudio.production.media.product;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;

import com.aistudio.budget.ExchangeRateService;
import com.aistudio.production.contract.MediaEffectPort;
import com.aistudio.production.contract.MediaProcessRunner.Scratch;
import com.aistudio.production.contract.MediaStageWork;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaEffectPort;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.media.provider.MediaSuppliers;
import com.aistudio.production.media.provider.ProviderInputs;
import com.aistudio.production.media.provider.ApprovedSku;
import com.aistudio.production.media.provider.ProviderBlocked;
import com.aistudio.production.cost.ProductionCostService;
import com.aistudio.production.media.storage.LocalMediaAssets;
import com.aistudio.production.media.storage.MediaWorkMapper;
import com.aistudio.production.planning.PlanningResultMapper;
import com.aistudio.shared.api.ApiException;

import tools.jackson.databind.json.JsonMapper;

/** Product work performed under the shared executor's current media lease. */
@Component
public class RealMediaWork {
    private static final String NARRATION_SKU = RealAttemptSuppliers.NARRATION;
    private static final String IMAGE_SKU = "fal-ai/flux/schnell";
    private static final String VIDEO_SKU = RealAttemptSuppliers.VIDEO;

    private final RealPaidItems paid;
    private final MediaSuppliers suppliers;
    private final StageSupport support;
    private final JsonMapper json;
    private final PlanningResultMapper planning;
    private final MediaWorkMapper items;
    private final LocalMediaAssets assets;
    private final ProductionCostService cost;
    private final ExchangeRateService rates;
    private final String audioRoot;
    private final MediaCueReviews reviews;
    private final MediaMotionReviews motionReviews;

    RealMediaWork(RealMediaEffectPort real, MediaEffectPort effects, MediaSuppliers suppliers,
            StageSupport support, JsonMapper json, PlanningResultMapper planning, MediaWorkMapper items,
            LocalMediaAssets assets, ProductionCostService cost, ExchangeRateService rates, MediaCueReviews reviews, MediaMotionReviews motionReviews,
            @Value("${ai-studio.production.media.audio-library-root:}") String audioRoot) {
        this.paid = new RealPaidItems(real, effects, suppliers, json);
        this.suppliers = suppliers;
        this.support = support;
        this.json = json;
        this.planning = planning;
        this.items = items;
        this.assets = assets;
        this.cost = cost;
        this.rates = rates;
        this.audioRoot = audioRoot;
        this.reviews = reviews;
        this.motionReviews = motionReviews;
    }

    public List<ApprovedSku> planningPrices() {
        return suppliers.approved().stream()
                .filter(sku -> approvedSkus().contains(sku.sku()) || ProviderInputs.nanoBanana(sku.sku()))
                .sorted(java.util.Comparator.comparing(ApprovedSku::sku))
                .toList();
    }

    public List<ApprovedSku> animationPrices(com.aistudio.channel.AnimationProfile animation) {
        return suppliers.approved().stream().filter(s -> "fal".equals(s.namespace())
                && (s.sku().equals(animation.imageModel()) || s.sku().equals(animation.videoModel())))
                .sorted(java.util.Comparator.comparing(ApprovedSku::sku)).toList();
    }

    public List<String> approvedSkus() {
        return List.of(NARRATION_SKU, IMAGE_SKU, VIDEO_SKU);
    }

    public RealMediaProfile.SupplierMode supplierMode() {
        return suppliers.mode();
    }

    public MediaStageWork.Result recoverCosts(MediaStageWork.Context context) {
        return paid.recoverCosts(context);
    }

    /**
     * Early sound check before a paid stage starts or freezes anything (no attempt is counted when it fails). It uses
     * the reviewed plan's scene estimates, because the measured narration timeline can only be read once the stage
     * holds a running media lease; the decisive check before any supplier dispatch is
     * {@link #audioUnavailable(MediaStageWork.Context)}. Returns {@code null} when ready.
     */
    public String audioUnavailable(long requestId, String profileJson) {
        return audioProblem(requestId, profileJson, null);
    }

    /**
     * Why the reviewed scene plan cannot be scored with the configured sound library, or {@code null}. Asked right
     * before the first new supplier dispatch of a paid stage (including a stage frozen before a restart), so a missing
     * or unverifiable sound never follows paid media. It runs RENDER's cue resolution with the frozen channel mood
     * ({@link AudioReadiness}). For IMAGE (stills and clips) it lays the cues on the measured narration timeline:
     * the scene lengths and segment ranges of the TTS alignment, read and verified under the current lease, exactly as
     * RENDER does. A request without a readable reviewed plan is left to the stage's own checks.
     */
    public String audioUnavailable(MediaStageWork.Context context) {
        return audioProblem(context.owner().requestId(), context.profileJson(),
                context.stage() == ProductionStage.IMAGE ? context : null);
    }

    private String audioProblem(long requestId, String profileJson, MediaStageWork.Context measuredFrom) {
        var result = planning.accepted(requestId, ProductionStage.SCENES);
        if (result == null || !PlanningJson.matches(result.bodyJson(), result.bodyHash())) {
            return null;
        }
        var scenes = json.readValue(result.bodyJson(), ProductionPlanning.Scenes.class);
        if (scenes.dynamicPlan() == null) {
            return null;
        }
        try {
            var profile = json.readValue(profileJson, RealMediaProfile.class);
            Map<String, Integer> sceneMs = new LinkedHashMap<>();
            Map<String, int[]> segmentsMs = Map.of();
            if (measuredFrom != null && profile.animation() == null) {
                var directions = new LinkedHashMap<String, Direction>();
                for (var scene : scenes.scenes()) {
                    directions.put(scene.id(), Direction.parse(scene.direction(), scene.transition()));
                }
                var stored = support.inputs(measuredFrom, ProductionStage.TTS, Role.ALIGNMENT, 1).getFirst();
                var alignment = json.readValue(support.read(measuredFrom, stored), ScriptAlignment.class);
                for (var measured : measuredScenes(scenes, directions, alignment)) {
                    sceneMs.put(measured.intent().id(), measured.narrationMs());
                }
                segmentsMs = alignment.millis();
            }
            // RENDER pairs the reviewed scenes with the plan by position (renderOrVerify)
            var ordered = scenes.scenes().stream()
                    .map(scene -> Direction.parse(scene.direction(), scene.transition())).toList();
            var cues = AudioReadiness.scenes(scenes.dynamicPlan(), ordered,
                    profile.creativeProfile().musicStyle(), profile.audioStyle(), sceneMs, segmentsMs);
            return AudioReadiness.problem(cues, audioLibrary());
        } catch (MediaFailure failure) {
            return failure.code();
        }
    }

    /** Minimum first-pass reservation before measured narration determines the final Wan buckets. */
    public Optional<BigDecimal> minimumAttemptKrw(RealMediaProfile profile,
            ProductionPlanning.Script script, com.aistudio.production.contract.ProductionSpec spec,
            java.time.Instant now) {
        if (profile.animation() != null) {
            var settings = profile.animation();
            var image = suppliers.sku("fal", settings.imageModel()).filter(s -> s.enabled() && s.validUntil().isAfter(now));
            var clip = suppliers.sku("fal", settings.videoModel()).filter(s -> s.enabled() && s.validUntil().isAfter(now));
            if (image.isEmpty() || clip.isEmpty()) {
                return Optional.empty();
            }
            try {
                BigDecimal total = BigDecimal.ZERO;
                var plan = ShotTimeline.actions(spec, PlanningJson.encode(spec).hash(), settings.bucketMarginFrames());
                for (var planned : plan.shots()) {
                    var shot = spec.shots().stream().filter(s -> s.id().equals(planned.id())).findFirst().orElseThrow();
                    var refs = ProviderInputs.KLEIN_EDIT.equals(settings.imageModel())
                            ? com.aistudio.production.contract.ProductionSpec.referenceFiles(shot, profile.references())
                                    .stream().map(r -> r.sha256()).distinct().toList() : List.<String>of();
                    var start = new ProviderInputs.KleinImage(1, "fal", settings.imageModel(), image.get().priceVersion(),
                            shot.id(), settings.prompt(shot, true), 1280, 720, refs);
                    var video = new ProviderInputs.LongCatVideo(1, "fal", settings.videoModel(), clip.get().priceVersion(),
                            shot.id(), settings.prompt(shot, false), "0".repeat(64), planned.bucketSeconds() * 30, 30);
                    for (var quote : List.of(ProviderInputs.quote(image.get(), start, now),
                            ProviderInputs.quote(clip.get(), video, now))) {
                        total = total.add(rates.productionMaximumKrw(quote.currency(), quote.maximumAmount()));
                    }
                }
                return Optional.of(total);
            } catch (ProviderBlocked | ApiException | IllegalArgumentException | MediaFailure blocked) {
                return Optional.empty();
            }
        }
        var video = suppliers.sku("fal", VIDEO_SKU).filter(sku -> sku.enabled() && sku.validUntil().isAfter(now)
                && profile.approvedSkus().contains(sku.sku()));
        var tts = suppliers.sku("gemini", NARRATION_SKU).filter(sku -> profile.approvedSkus().contains(sku.sku()));
        if (video.isEmpty() || tts.isEmpty()) {
            return Optional.empty();
        }
        try {
            var clip = video.orElseThrow();
            BigDecimal secondsPrice = clip.unitPrices().get(ApprovedSku.Unit.SECOND);
            if (secondsPrice == null) {
                return Optional.empty();
            }
            BigDecimal original = secondsPrice.multiply(BigDecimal.valueOf(ProviderInputs.VIDEO_SECONDS.getFirst()))
                    .setScale(6, java.math.RoundingMode.CEILING);
            BigDecimal clipPrice = rates.productionMaximumKrw(clip.currency(), original);
            var narrationSku = tts.orElseThrow();
            var narration = RealItemInputs.narration(profile, narrationSku, script);
            var quote = ProviderInputs.quote(narrationSku,
                    json.readValue(narration.input().json(), ProviderInputs.Narration.class), now);
            BigDecimal total = rates.productionMaximumKrw(quote.currency(), quote.maximumAmount());
            for (var shot : spec.shots()) {
                var image = suppliers.nanoImageEstimate(shot.characters().isEmpty()
                        ? ProviderInputs.NANO_BANANA_TEXT : ProviderInputs.NANO_BANANA_EDIT);
                var frame = image.filter(price -> price.validUntil().isAfter(now)).orElse(null);
                if (frame == null) {
                    return Optional.empty();
                }
                total = total.add(clipPrice).add(rates.productionMaximumKrw(frame.currency(), frame.maximumAmount()));
            }
            return Optional.of(total);
        } catch (ProviderBlocked | ApiException unavailable) {
            // Let the planning stage distinguish a missing estimate from an over-budget estimate.
            return Optional.empty();
        }
    }

    public String priceVersion() {
        return suppliers.sku("gemini", NARRATION_SKU).map(sku -> sku.priceVersion()).orElse("UNAVAILABLE");
    }

    public RealItemInputs.Item narration(RealMediaProfile profile, ProductionPlanning.Script script) {
        var sku = suppliers.sku("gemini", NARRATION_SKU).filter(candidate ->
                candidate.priceVersion().equals(profile.priceVersion())
                && candidate.endpoint().equals(NARRATION_SKU)
                && profile.approvedSkus().contains(candidate.sku())).orElse(null);
        return sku == null ? null : RealItemInputs.narration(profile, sku, script);
    }

    public MediaStageWork.Result run(MediaStageWork.Context context) {
        if (context.stage() == ProductionStage.IMAGE) {
            try {
                return images(context);
            } catch (ProviderBlocked blocked) {
                return blocked(blocked.code());
            } catch (MediaFailure failure) {
                return blocked(failure.code());
            } catch (ApiException failure) {
                return blocked("MEDIA_PLAN_PREREQUISITE");
            }
        }
        if (context.stage() != ProductionStage.TTS) {
            try {
                return local(context);
            } catch (MediaFailure failure) {
                return new MediaStageWork.Result(failure.kind() == MediaFailure.Kind.RETRY
                        ? MediaStageWork.Outcome.RETRY : MediaStageWork.Outcome.BLOCKED, failure.code());
            } catch (java.io.IOException failure) {
                return new MediaStageWork.Result(MediaStageWork.Outcome.RETRY, "MEDIA_PUBLISH_FAILED");
            }
        }
        if (context.items().size() != 1) {
            return new MediaStageWork.Result(MediaStageWork.Outcome.BLOCKED, "PROVIDER_SKU_UNAPPROVED");
        }
        var input = json.readValue(context.items().getFirst().inputJson(), ProviderInputs.Narration.class);
        var parts = input.parts().stream().map(part -> Map.entry(part.segmentId(), part.text())).toList();
        var result = paid.run(context.owner(), context.items(), sha -> null,
                item -> new RealPaidItems.Shaping(parts, 0, null), context.cancelled(),
                () -> audioUnavailable(context));
        if (result.outcome() != MediaStageWork.Outcome.APPLIED || context.cancelled().getAsBoolean()) {
            return result;
        }
        try {
            var pcm = support.inputs(context, context.stage(), Role.PCM_AUDIO, 1).getFirst();
            var timing = support.inputs(context, context.stage(), Role.ALIGNMENT, 1).getFirst();
            Wav wav = Wav.parse(support.read(context, pcm));
            ScriptAlignment alignment = json.readValue(support.read(context, timing), ScriptAlignment.class);
            if (wav.channels() != 1 || wav.sampleRate() != Alignment.RATE
                    || !ScriptAlignment.build(wav.mono(), wav.sampleRate(), parts).equals(alignment)) {
                return new MediaStageWork.Result(MediaStageWork.Outcome.BLOCKED, "MEDIA_ALIGNMENT_INVALID");
            }
            if (wav.frames() < 40L * wav.sampleRate() || wav.frames() > 60L * wav.sampleRate()) {
                return new MediaStageWork.Result(MediaStageWork.Outcome.BLOCKED, "MEDIA_NARRATION_DURATION");
            }
            return result;
        } catch (MediaFailure failure) {
            return new MediaStageWork.Result(MediaStageWork.Outcome.BLOCKED, failure.code());
        }
    }

    record FrozenPlan(String scenesHash, String alignmentHash, MediaPlanner.Plan selection) {}

    private MediaStageWork.Result images(MediaStageWork.Context context) {
        long requestId = context.owner().requestId();
        var profile = json.readValue(context.profileJson(), RealMediaProfile.class);
        if (profile.subtitlesEnabled()) {
            return blocked("MEDIA_REAL_SUBTITLE_UNSUPPORTED");
        }
        var result = planning.accepted(requestId, ProductionStage.SCENES);
        if (result == null || !PlanningJson.matches(result.bodyJson(), result.bodyHash())
                || json.readValue(result.validationJson(), ProductionPlanning.Validation.class).blocked()) {
            return blocked("MEDIA_PLANNING_MISMATCH");
        }
        var scenes = json.readValue(result.bodyJson(), ProductionPlanning.Scenes.class);
        if (scenes.dynamicPlan() == null || scenes.scenes().isEmpty()) {
            return blocked("MEDIA_PLAN_INCOMPLETE");
        }
        var alignment = support.inputs(context, ProductionStage.TTS, Role.ALIGNMENT, 1).getFirst();
        var directions = new LinkedHashMap<String, Direction>();
        var byId = new LinkedHashMap<String, ProductionPlanning.Scene>();
        for (var scene : scenes.scenes()) {
            directions.put(scene.id(), Direction.parse(scene.direction(), scene.transition()));
            byId.put(scene.id(), scene);
        }
        var storedPlan = items.items(requestId, ProductionStage.RENDER);
        FrozenPlan plan;
        if (storedPlan.isEmpty()) {
            var image = sku(profile, IMAGE_SKU);
            var measured = measuredScenes(scenes, directions,
                    json.readValue(support.read(context, alignment), ScriptAlignment.class));
            var first = scenes.scenes().getFirst();
            var imageInput = RealItemInputs.image(requestId, profile.creativeProfile().visualStyle(),
                    first, directions.get(first.id()), image);
            var imageMaximum = maxKrw(imageInput);
            var videoPrices = new LinkedHashMap<Integer, java.math.BigDecimal>();
            if (profile.approvedSkus().contains(VIDEO_SKU) && suppliers.sku("fal", VIDEO_SKU).isPresent()) {
                try {
                    var video = sku(profile, VIDEO_SKU);
                    for (int seconds : ProviderInputs.VIDEO_SECONDS) {
                        // Quote only. The start-frame hash is resolved from an adopted image before the video item exists.
                        var quoteInput = new ProviderInputs.Video(ProviderInputs.SCHEMA, video.namespace(), video.sku(),
                                video.priceVersion(), first.id(), "Price check", "", "0".repeat(64), seconds, "720p");
                        videoPrices.put(seconds, maxKrw(new RealItemInputs.Item("quote", PlanningJson.encode(quoteInput))));
                    }
                } catch (ProviderBlocked e) {
                    videoPrices.clear();
                }
            }
            var selection = MediaPlanner.plan(measured, new MediaPlanner.Prices(imageMaximum, videoPrices, false),
                    cost.remainingMediaKrw(context.owner()));
            plan = new FrozenPlan(result.bodyHash(), alignment.identity().sha256(), selection);
            var inputs = new ArrayList<LocalMediaAssets.Input>();
            String encoded = support.encodeText(plan);
            inputs.add(new LocalMediaAssets.Input(ProductionStage.RENDER, "video", 1,
                    new PlanningJson.Encoded(encoded, com.aistudio.content.command.CanonicalJson.sha256Hex(encoded))));
            if (selection.status() == MediaPlanner.Status.READY) {
                for (var stage : List.of(ProductionStage.SUBTITLE, ProductionStage.METADATA, ProductionStage.QC)) {
                    inputs.add(new LocalMediaAssets.Input(stage, "video", 1,
                            PlanningJson.encode(Map.of("planSha256",
                                    com.aistudio.content.command.CanonicalJson.sha256Hex(encoded)))));
                }
                append(inputs, RealItemInputs.images(requestId, profile.creativeProfile().visualStyle(),
                        scenes.scenes(), directions, selection, image), 1);
            }
            assets.freezeInputs(context, inputs);
        } else {
            var row = storedPlan.getFirst();
            if (storedPlan.size() != 1 || !PlanningJson.matches(row.inputJson(), row.inputSha256())) {
                return blocked("MEDIA_PLAN_INTEGRITY");
            }
            plan = json.readValue(row.inputJson(), FrozenPlan.class);
        }
        if (!plan.scenesHash().equals(result.bodyHash()) || !plan.alignmentHash().equals(alignment.identity().sha256())) {
            return blocked("MEDIA_PLAN_INTEGRITY");
        }
        if (plan.selection().status() == MediaPlanner.Status.HOLD) {
            return new MediaStageWork.Result(MediaStageWork.Outcome.HOLD, "MEDIA_PLAN_HOLD");
        }
        // The sound library is checked right before the first new dispatch (stills and clips), not here, so a frozen
        // but unsent stage waits for recovery instead of failing, and sent items are still recovered.
        var current = effectItems(requestId);
        int imageCount = plan.selection().choices().stream().mapToInt(MediaPlanner.Choice::images).sum();
        var stills = paid.run(context.owner(), current.subList(0, imageCount), sha -> null,
                item -> new RealPaidItems.Shaping(List.of(), 0, null), context.cancelled(),
                () -> audioUnavailable(context));
        if (stills.outcome() != MediaStageWork.Outcome.APPLIED || context.cancelled().getAsBoolean()) {
            return stills;
        }
        return clips(context, plan, byId, directions, profile, imageCount);
    }

    private MediaStageWork.Result clips(MediaStageWork.Context context, FrozenPlan plan,
            Map<String, ProductionPlanning.Scene> scenes, Map<String, Direction> directions,
            RealMediaProfile profile, int size) {
        var choices = plan.selection().choices().stream().filter(choice -> choice.videoSeconds() > 0).toList();
        if (choices.isEmpty()) {
            return new MediaStageWork.Result(MediaStageWork.Outcome.APPLIED, null);
        }
        var stills = new LinkedHashMap<String, com.aistudio.production.contract.MediaAssets.Stored>();
        var frames = new LinkedHashMap<String, com.aistudio.production.contract.MediaAssets.Stored>();
        for (var image : assets.inputs(context, ProductionStage.IMAGE, Role.NORMALIZED_IMAGE)) {
            stills.put(image.targetKey(), image);
            frames.put(image.identity().sha256(), image);
        }
        long request = context.owner().requestId();
        var current = effectItems(request);
        if (current.size() == size) {
            var additions = new ArrayList<LocalMediaAssets.Input>();
            var video = sku(profile, VIDEO_SKU);
            var inputs = choices.stream().map(choice -> {
                var frame = stills.get("image:" + choice.sceneId());
                if (frame == null) {
                    throw MediaFailure.blocked("MEDIA_INPUT_INCOMPLETE", "Clip start frame is missing");
                }
                try (var ignored = support.open(context, frame)) {
                    return RealItemInputs.video(scenes.get(choice.sceneId()), directions.get(choice.sceneId()), choice,
                            frame.identity().sha256(), video, profile.creativeProfile().visualStyle());
                } catch (java.io.IOException e) {
                    throw MediaFailure.blocked("MEDIA_INPUT_INTEGRITY", "Clip start frame could not be verified");
                }
            }).toList();
            append(additions, inputs, size + 1);
            assets.freezeInputs(context, additions);
            current = effectItems(request);
        }
        return paid.run(context.owner(), current.subList(size, current.size()), sha -> {
            var frame = frames.get(sha);
            if (frame == null) {
                throw new java.io.IOException("Frozen start frame unavailable");
            }
            return support.read(context, frame);
        }, item -> {
            var input = json.readValue(item.inputJson(), ProviderInputs.Video.class);
            return new RealPaidItems.Shaping(List.of(), input.durationSeconds() * 1000,
                    () -> MediaTools.open(support.runner(), new Scratch(request, item.id(), context.attemptNo()),
                            context.cancelled()));
        }, context.cancelled(), () -> audioUnavailable(context));
    }

    private List<MediaStageWork.Item> effectItems(long request) {
        return items.items(request, ProductionStage.IMAGE).stream().map(item -> {
            if (!PlanningJson.matches(item.inputJson(), item.inputSha256())) {
                throw MediaFailure.blocked("MEDIA_INPUT_INTEGRITY", "Frozen image input changed");
            }
            return new MediaStageWork.Item(item.id(), item.ordinal(), item.inputJson(), item.inputSha256(),
                    item.state(), item.operationId());
        }).toList();
    }

    private static void append(List<LocalMediaAssets.Input> out, List<RealItemInputs.Item> inputs, int ordinal) {
        for (var input : inputs) {
            out.add(new LocalMediaAssets.Input(ProductionStage.IMAGE, input.targetKey(), ordinal++, input.input()));
        }
    }

    private ApprovedSku sku(RealMediaProfile profile, String id) {
        return suppliers.sku("fal", id).filter(candidate -> profile.approvedSkus().contains(id)
                && profile.priceVersion().equals(candidate.priceVersion()) && id.equals(candidate.endpoint()))
                .orElseThrow(() -> new ProviderBlocked("PROVIDER_SKU_UNAPPROVED", "Missing approved media SKU"));
    }

    private java.math.BigDecimal maxKrw(RealItemInputs.Item input) {
        var quote = suppliers.quote(input.input().json(), sha -> null);
        return rates.productionMaximumKrw(quote.currency(), quote.maximumAmount());
    }

    private static List<MediaPlanner.SceneInput> measuredScenes(ProductionPlanning.Scenes scenes,
            Map<String, Direction> directions, ScriptAlignment alignment) {
        var ranges = alignment.millis();
        var intents = scenes.dynamicPlan().scenes();
        if (intents.size() != scenes.scenes().size()) {
            throw MediaFailure.blocked("MEDIA_ALIGNMENT_INVALID", "Scene count differs from reviewed plan");
        }
        var measured = new ArrayList<MediaPlanner.SceneInput>();
        int previous = 0;
        for (int i = 0; i < intents.size(); i++) {
            var intent = intents.get(i);
            var scene = scenes.scenes().get(i);
            if (!scene.id().equals(intent.id()) || !scene.segmentIds().equals(intent.segmentIds())) {
                throw MediaFailure.blocked("MEDIA_ALIGNMENT_INVALID", "Scene differs from reviewed plan");
            }
            int start = previous;
            for (String segment : scene.segmentIds()) {
                int[] range = ranges.get(segment);
                if (range == null || range[0] != previous || range[1] <= previous) {
                    throw MediaFailure.blocked("MEDIA_ALIGNMENT_INVALID", "Narration intervals are not contiguous");
                }
                previous = range[1];
            }
            measured.add(new MediaPlanner.SceneInput(intent, directions.get(intent.id()), previous - start));
        }
        if (previous != alignment.durationMs()) {
            throw MediaFailure.blocked("MEDIA_ALIGNMENT_INVALID", "Scene coverage differs from narration");
        }
        return measured;
    }

    private static MediaStageWork.Result blocked(String code) {
        return new MediaStageWork.Result(MediaStageWork.Outcome.BLOCKED, code);
    }

    private MediaStageWork.Result local(MediaStageWork.Context context) throws java.io.IOException {
        if (context.items().size() != 1) {
            return blocked("MEDIA_INPUT_INCOMPLETE");
        }
        var item = context.items().getFirst();
        if ("APPLIED".equals(item.state())) {
            return new MediaStageWork.Result(MediaStageWork.Outcome.APPLIED, null);
        }
        var profile = json.readValue(context.profileJson(), RealMediaProfile.class);
        if (profile.subtitlesEnabled()) {
            return blocked("MEDIA_REAL_SUBTITLE_UNSUPPORTED");
        }
        var row = items.items(context.owner().requestId(), ProductionStage.RENDER).getFirst();
        if (!PlanningJson.matches(row.inputJson(), row.inputSha256())) {
            return blocked("MEDIA_PLAN_INTEGRITY");
        }
        var plan = json.readValue(row.inputJson(), FrozenPlan.class);
        if (context.stage() != ProductionStage.RENDER
                && !row.inputSha256().equals(json.readTree(item.inputJson()).path("planSha256").asString())) {
            return blocked("MEDIA_PLAN_INTEGRITY");
        }
        var base = Map.of("schemaVersion", 1, "planSha256", row.inputSha256(),
                "profileSha256", context.profileHash(), "subtitles", "OFF");
        switch (context.stage()) {
            case SUBTITLE -> assets.publish(context, List.of());
            case METADATA -> assets.publish(context, List.of(payload(Role.MEDIA_METADATA, support.encode(base), base)));
            case RENDER, QC -> {
                return renderOrVerify(context, plan, base, profile);
            }
            default -> {
                return blocked("REAL_MEDIA_STAGE_UNAVAILABLE");
            }
        }
        return new MediaStageWork.Result(MediaStageWork.Outcome.APPLIED, null);
    }

    private MediaStageWork.Result renderOrVerify(MediaStageWork.Context context, FrozenPlan plan, Map<String, ?> base,
            RealMediaProfile profile)
            throws java.io.IOException {
        var accepted = planning.accepted(context.owner().requestId(), ProductionStage.SCENES);
        if (accepted == null || !plan.scenesHash().equals(accepted.bodyHash())
                || !PlanningJson.matches(accepted.bodyJson(), accepted.bodyHash())) {
            return blocked("MEDIA_PLAN_INTEGRITY");
        }
        var scenes = json.readValue(accepted.bodyJson(), ProductionPlanning.Scenes.class);
        var timing = support.inputs(context, ProductionStage.TTS, Role.ALIGNMENT, 1).getFirst();
        if (!plan.alignmentHash().equals(timing.identity().sha256())) {
            return blocked("MEDIA_PLAN_INTEGRITY");
        }
        var alignment = json.readValue(support.read(context, timing), ScriptAlignment.class);
        var directions = scenes.scenes().stream().map(scene -> Direction.parse(scene.direction(), scene.transition())).toList();
        var shots = Shots.timeline(plan.selection().choices(), directions);
        var images = indexed(context, Role.NORMALIZED_IMAGE);
        var videos = indexed(context, Role.NORMALIZED_VIDEO);
        var tools = MediaTools.open(support.runner(), new Scratch(context.owner().requestId(),
                context.items().getFirst().id(), context.attemptNo()), context.cancelled());
        var composer = new RealComposer(tools, json);
        var shotMedia = new ArrayList<RealComposer.ShotMedia>();
        var sceneAudio = new ArrayList<CueSheet.SceneAudio>();
        var evidence = new ArrayList<RealQc.SceneEvidence>();
        var uncertain = new ArrayList<MediaMotionReviews.Scene>();
        var ranges = alignment.millis();
        for (int i = 0; i < shots.size(); i++) {
            var shot = shots.get(i);
            var intent = scenes.dynamicPlan().scenes().get(i);
            var image = images.get("image:" + shot.sceneId());
            var sprite = images.get("sprite:" + shot.sceneId());
            var video = videos.get("video:" + shot.sceneId());
            byte[] clip = video == null ? null : support.read(context, video);
            var probe = clip == null || shot.kind() != Shots.Kind.CLIP ? null
                    : composer.probe("motion" + i + ".mp4", clip, shot);
            if (probe != null && probe.confidentPeak()) {
                shot = shot.withHit(probe.peakMs());
            }
            shotMedia.add(new RealComposer.ShotMedia(shot, support.read(context, image),
                    sprite == null ? null : support.read(context, sprite), clip));
            var sceneRanges = new LinkedHashMap<String, int[]>();
            intent.segmentIds().forEach(segment -> sceneRanges.put(segment, ranges.get(segment)));
            var sounds = CueSheet.withChannelMood(intent.soundEvents(), profile.creativeProfile().musicStyle(),
                    profile.audioStyle());
            sceneAudio.add(new CueSheet.SceneAudio(shot, sounds, sceneRanges, probe,
                    (video != null ? video : sprite != null ? sprite : image).identity().sha256()));
            var observed = new RealQc.SceneEvidence(shot.sceneId(), intent.subjectMotionRequired(), shot.kind(), probe);
            evidence.add(observed);
            if (observed.motionRequired() && !RealQc.subjectMotion(observed)) {
                if (shot.kind() != Shots.Kind.CLIP || video == null) {
                    return blocked("MEDIA_SUBJECT_MOTION_MISSING");
                }
                var planned = scenes.scenes().get(i);
                uncertain.add(new MediaMotionReviews.Scene(shot.sceneId(), Long.toString(video.id()),
                        video.identity().sha256(), java.util.Objects.toString(planned.direction(), ""),
                        java.util.Objects.toString(planned.visualDescription(), ""), "SUBJECT_MOTION_UNCERTAIN"));
            }
        }
        var library = audioLibrary();
        var cues = CueSheet.resolve(sceneAudio, Map.of(), library.library(), java.util.Set.of());
        if (cues.awaitingReview()) {
            var waiting = cues.cues().stream().filter(cue -> cue.status() == CueSheet.Status.NEEDS_REVIEW).toList();
            if (waiting.stream().anyMatch(cue -> cue.basis() == CueSheet.Basis.NO_SOUND)) {
                return blocked("MEDIA_AUDIO_UNAVAILABLE");
            }
            var required = waiting.stream().map(cue -> {
                var shot = shots.stream().filter(s -> s.sceneId().equals(cue.sceneId())).findFirst().orElseThrow();
                var preview = videos.get("video:" + cue.sceneId());
                return new MediaCueReviews.Cue(cue.key(), cue.sceneId(), cue.category().name(), shot.startMs(),
                        shot.startMs() + shot.durationMs() - 1, preview == null ? null : Long.toString(preview.id()));
            }).toList();
            var hashes = new java.util.TreeMap<String, String>();
            images.forEach((key, asset) -> hashes.put(key, asset.identity().sha256()));
            videos.forEach((key, asset) -> hashes.put(key, asset.identity().sha256()));
            String hash = PlanningJson.encode(Map.of("plan", base.get("planSha256"), "cues", cues.sha256(),
                    "library", library.librarySha256(), "assets", hashes)).hash();
            var review = context.stage() == ProductionStage.RENDER
                    ? reviews.pending(context.owner(), hash, required) : reviews.read(context.owner().requestId());
            if (review == null || !hash.equals(review.sourceSha256())) {
                return blocked("MEDIA_CUE_REVIEW_STALE");
            }
            if (review.positions() == null) {
                return new MediaStageWork.Result(MediaStageWork.Outcome.HOLD, "MEDIA_CUE_REVIEW_REQUIRED");
            }
            cues = CueSheet.resolve(sceneAudio, review.positions(), library.library(), java.util.Set.of());
            if (cues.awaitingReview()) {
                return blocked("MEDIA_AUDIO_UNAVAILABLE");
            }
        }
        String motionHash = "";
        Map<String, String> approvals = Map.of();
        if (!uncertain.isEmpty()) {
            motionHash = PlanningJson.encode(Map.of("plan", base.get("planSha256"),
                    "scenes", accepted.bodyHash(), "targets", uncertain)).hash();
            var review = context.stage() == ProductionStage.RENDER
                    ? motionReviews.pending(context.owner(), motionHash, uncertain)
                    : motionReviews.read(context.owner().requestId());
            if (review == null || !motionHash.equals(review.sourceSha256())
                    || !review.approvals().keySet().containsAll(uncertain.stream().map(MediaMotionReviews.Scene::sceneId).toList())) {
                return context.stage() == ProductionStage.RENDER
                        ? new MediaStageWork.Result(MediaStageWork.Outcome.HOLD, MediaMotionReviews.HOLD_CODE)
                        : blocked("MEDIA_MOTION_REVIEW_STALE");
            }
            approvals = review.approvals();
        }
        if (context.stage() == ProductionStage.RENDER) {
            var pcm = support.inputs(context, ProductionStage.TTS, Role.PCM_AUDIO, 1).getFirst();
            var output = composer.compose(shotMedia, support.read(context, pcm), cues, library);
            var lineage = new LinkedHashMap<String, Object>(base);
            lineage.put("mix", output.report());
            lineage.put("cueSheetSha256", cues.sha256());
            lineage.put("audioLibrarySha256", library.librarySha256());
            lineage.put("motionReviewSha256", motionHash);
            assets.publish(context, List.of(payload(Role.MP4, output.mp4(), lineage)));
        } else {
            var video = support.inputs(context, ProductionStage.RENDER, Role.MP4, 1).getFirst();
            var lineage = json.readTree(assets.lineage(context, video));
            if (!base.get("planSha256").equals(lineage.path("planSha256").asString())
                    || !motionHash.equals(lineage.path("motionReviewSha256").asString(""))
                    || !cues.sha256().equals(lineage.path("cueSheetSha256").asString())
                    || !library.librarySha256().equals(lineage.path("audioLibrarySha256").asString())) {
                return blocked("MEDIA_RENDER_INPUT_CHANGED");
            }
            tools.copy(RealComposer.OUTPUT, support.open(context, video));
            var qc = RealQc.check(tools, composer, RealComposer.OUTPUT, alignment.durationMs(), evidence, cues,
                    approvals.keySet());
            if (!qc.pass()) {
                return blocked("MEDIA_QC_FAILED");
            }
            var manifest = new LinkedHashMap<String, Object>(base);
            manifest.put("mp4Sha256", video.identity().sha256());
            if (!motionHash.isEmpty()) {
                manifest.put("motionReviewSha256", motionHash);
            }
            manifest.put("cueSheetSha256", cues.sha256());
            manifest.put("audioLibrarySha256", library.librarySha256());
            manifest.put("assets", java.util.stream.Stream.concat(images.values().stream(), videos.values().stream())
                    .map(asset -> Map.of("target", asset.targetKey(), "sha256", asset.identity().sha256(),
                            "role", asset.role().name())).toList());
            var usedSounds = cues.placed().stream().map(CueSheet.Cue::soundId)
                    .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
            manifest.put("sounds", library.library().sounds().stream().filter(sound -> usedSounds.contains(sound.id()))
                    .map(sound -> Map.of("id", sound.id(), "sha256", sound.sha256(), "rights", sound.rights(),
                            "source", sound.sourceUrl(), "attribution", sound.attribution())).toList());
            assets.publish(context, List.of(payload(Role.QC_REPORT, support.encode(qc), base),
                    payload(Role.MANIFEST, support.encode(manifest), base)));
        }
        return new MediaStageWork.Result(MediaStageWork.Outcome.APPLIED, null);
    }

    private Map<String, com.aistudio.production.contract.MediaAssets.Stored> indexed(
            MediaStageWork.Context context, Role role) {
        var result = new LinkedHashMap<String, com.aistudio.production.contract.MediaAssets.Stored>();
        assets.inputs(context, ProductionStage.IMAGE, role).forEach(asset -> result.put(asset.targetKey(), asset));
        return result;
    }

    private MediaEffectPort.Payload payload(Role role, byte[] bytes, Map<String, ?> lineage) {
        String rights = support.encodeText(FixtureCatalog.rightsRecord(
                FixtureCatalog.derived(java.time.Instant.now().toString()), "", List.of()));
        return new MediaEffectPort.Payload(role, role == Role.MP4 ? "video/mp4" : "application/json",
                bytes.length, support.encodeText(lineage), rights, () -> new java.io.ByteArrayInputStream(bytes));
    }

    private AudioLibrary.Loaded audioLibrary() {
        if (audioRoot.isBlank()) {
            throw MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE", "No rights-verified audio library configured");
        }
        return AudioLibrary.load(java.nio.file.Path.of(audioRoot), json);
    }
}
