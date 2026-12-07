package com.aistudio.production.media.product;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.media.provider.ApprovedSku;
import com.aistudio.production.media.provider.ProviderInputs;

/**
 * Builds the frozen supplier inputs of a {@code v2-media-2} request. These are the documents the shared freeze
 * stores on media items (target keys {@code narration}, {@code image:<scene>}, {@code sprite:<scene>},
 * {@code video:<scene>}); the cost port compares their SKU identity with the approved quote and the adapters
 * compute the maximum charge from them alone. Prompts carry only fixed English style phrases plus the reviewed
 * scene text; nothing here is executed.
 */
public final class RealItemInputs {
    /** Output token cap of the whole-script narration: 60 s at the observed 25 audio tokens/s, plus margin. */
    public static final int NARRATION_OUTPUT_TOKENS = 1_700;
    public static final int IMAGE_WIDTH = 720;
    public static final int IMAGE_HEIGHT = 1280;
    static final String NEGATIVE_VIDEO = "camera shake, cuts, zoom, text, captions, logo, watermark, extra limbs, "
            + "distorted face, style change";
    static final String SPRITE_BACKGROUND = "isolated on a perfectly flat pure green (#00FF00) background, no shadow, "
            + "no ground, no other objects";

    public record Item(String targetKey, PlanningJson.Encoded input) {}

    private RealItemInputs() {}

    public static String narrationStyle(RealMediaProfile profile, boolean hook) {
        if (profile.prompts() != null) {
            // Styles frozen at request creation; a later deployment never changes them for this request.
            if (!com.aistudio.production.contract.FrozenPrompts.supported(profile.prompts())) {
                throw MediaFailure.blocked("MEDIA_PROMPTS_UNSUPPORTED", "Frozen prompt snapshot format is not supported");
            }
            return hook ? profile.prompts().narrationHookStyle() : profile.prompts().narrationStyle();
        }
        if (profile.contentStrategy() != null) {
            // Fixed channel narration style (frozen with the strategy pack); the hook cue is the only addition.
            var pack = com.aistudio.production.content.ContentStrategies.require(profile.contentStrategy());
            if (!pack.sha256().equals(profile.contentStrategySha256())) {
                throw MediaFailure.blocked("MEDIA_STRATEGY_CHANGED", "Content strategy differs from the frozen pack");
            }
            String style = pack.narrationStyle();
            return hook ? style + " Open the first line as a natural, curious hook." : style;
        }
        boolean korean = profile.language().toLowerCase(java.util.Locale.ROOT).startsWith("ko");
        String language = korean ? "Korean" : "conversational " + languageName(profile.language());
        String base = switch (profile.audioStyle()) {
            case "CINEMATIC_COMEDY" -> "Deadpan, dry " + (korean ? "Korean " : "") + "science-comedy narrator in natural "
                    + language + ". Natural conversational pace, clear pronunciation of numbers and units, subtle comic timing";
            default -> "Clear, natural " + language + " narration with light comic timing";
        };
        var creative = profile.creativeProfile();
        String direction = base + ". Delivery tone: " + creative.narrationTone()
                + ". Humor: " + creative.humorStyle() + " at " + creative.humorIntensity() + " out of 5.";
        return hook ? direction + " Open with an urgent, curious hook." : direction;
    }

    private static String languageName(String tag) {
        String name = java.util.Locale.forLanguageTag(tag).getDisplayLanguage(java.util.Locale.ENGLISH);
        return name.isBlank() ? tag : name;
    }

    /** One whole-script narration item (H03). Pause tags in the reviewed text are kept as spoken directions. */
    public static Item narration(RealMediaProfile profile, ApprovedSku sku, ProductionPlanning.Script script) {
        List<ProviderInputs.Part> parts = new ArrayList<>();
        for (var segment : script.segments()) {
            boolean hook = script.hookSegmentIds() != null && script.hookSegmentIds().contains(segment.id());
            parts.add(new ProviderInputs.Part(segment.id(), segment.narration(), narrationStyle(profile, hook)));
        }
        int inputTokens = ProviderInputs.Narration.sentBytes(parts) + 256;
        var input = new ProviderInputs.Narration(ProviderInputs.SCHEMA, sku.namespace(), sku.sku(), sku.priceVersion(),
                profile.voiceId(), profile.language(), inputTokens, NARRATION_OUTPUT_TOKENS, parts);
        return new Item("narration", PlanningJson.encode(input));
    }

    /** Scene still or I2V start frame. The seed is derived from the request and scene so a retake is explicit. */
    public static Item image(long requestId, String visualStyle, ProductionPlanning.Scene scene, Direction direction,
            ApprovedSku sku) {
        String prompt = "Vertical 9:16 composition. " + nz(visualStyle) + ". " + direction.imagePromptHint() + ". "
                + scene.imagePrompt() + ". No text, no letters, no logos, no watermark.";
        var input = new ProviderInputs.Image(ProviderInputs.SCHEMA, sku.namespace(), sku.sku(), sku.priceVersion(),
                scene.id(), clip(prompt, 2000), IMAGE_WIDTH, IMAGE_HEIGHT, 4, seed(requestId, scene.id(), "image"));
        return new Item("image:" + scene.id(), PlanningJson.encode(input));
    }

    /** Subject sprite of a procedural shot, generated on a chroma background and keyed locally. */
    public static Item sprite(long requestId, String visualStyle, ProductionPlanning.Scene scene, Direction direction,
            ApprovedSku sku) {
        String prompt = "Vertical 9:16. " + nz(visualStyle) + ". Single character or prop, centred, full figure: "
                + (direction.text().isBlank() ? scene.visualDescription() : direction.text()) + ". "
                + SPRITE_BACKGROUND + ". No text.";
        var input = new ProviderInputs.Image(ProviderInputs.SCHEMA, sku.namespace(), sku.sku(), sku.priceVersion(),
                scene.id(), clip(prompt, 2000), IMAGE_WIDTH, IMAGE_HEIGHT, 4, seed(requestId, scene.id(), "sprite"));
        return new Item("sprite:" + scene.id(), PlanningJson.encode(input));
    }

    /** Image-to-video clip from the scene's verified start frame. */
    public static Item video(ProductionPlanning.Scene scene, Direction direction, MediaPlanner.Choice choice,
            String startFrameSha256, ApprovedSku sku) {
        return video(scene, direction, choice, startFrameSha256, sku, "");
    }

    static Item video(ProductionPlanning.Scene scene, Direction direction, MediaPlanner.Choice choice,
            String startFrameSha256, ApprovedSku sku, String visualStyle) {
        if (choice.videoSeconds() < 2) {
            throw new IllegalArgumentException("Choice has no supplier clip");
        }
        String prompt = "Locked composition, the subject itself moves: " + direction.videoPrompt()
                + (visualStyle.isBlank() ? "" : ". Visual style: " + visualStyle);
        var input = new ProviderInputs.Video(ProviderInputs.SCHEMA, sku.namespace(), sku.sku(), sku.priceVersion(),
                scene.id(), clip(prompt, 2000), NEGATIVE_VIDEO, startFrameSha256, choice.videoSeconds(), "720p");
        return new Item("video:" + scene.id(), PlanningJson.encode(input));
    }

    /** v2-media-3 freezes the accepted shot prompt and the hash of its adopted image. */
    static PlanningJson.Encoded attemptVideo(com.aistudio.production.contract.ProductionSpec.Shot shot,
            String startFrameSha256, int seconds, ApprovedSku sku) {
        return PlanningJson.encode(new ProviderInputs.Video(ProviderInputs.SCHEMA, sku.namespace(), sku.sku(),
                sku.priceVersion(), shot.id(), shot.videoPrompt(), NEGATIVE_VIDEO, startFrameSha256, seconds, "720p"));
    }

    /** Images first (the I2V start frames must exist before their clips), in scene order. */
    public static List<Item> images(long requestId, String visualStyle, List<ProductionPlanning.Scene> scenes,
            Map<String, Direction> directions, MediaPlanner.Plan plan, ApprovedSku image) {
        if (plan.status() != MediaPlanner.Status.READY) {
            throw new IllegalArgumentException("A held plan never freezes media items");
        }
        Map<String, ProductionPlanning.Scene> byId = new LinkedHashMap<>();
        scenes.forEach(s -> byId.put(s.id(), s));
        List<Item> items = new ArrayList<>();
        for (var choice : plan.choices()) {
            var scene = byId.get(choice.sceneId());
            var direction = directions.get(choice.sceneId());
            items.add(image(requestId, visualStyle, scene, direction, image));
            if (choice.images() > 1) {
                items.add(sprite(requestId, visualStyle, scene, direction, image));
            }
        }
        return items;
    }

    static long seed(long requestId, String sceneId, String kind) {
        String hex = FixtureCatalog.sha256((requestId + ":" + sceneId + ":" + kind).getBytes(StandardCharsets.UTF_8));
        return Long.parseLong(hex.substring(0, 8), 16);
    }

    private static String nz(String value) {
        return value == null || value.isBlank() ? "Stylized 3D cinematic comedy illustration" : value;
    }

    private static String clip(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
