package com.aistudio.production.media.product;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;

import javax.imageio.ImageIO;

import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionSpec.Reference;
import com.aistudio.production.cost.EffectAttemptService.Review;

/** Versioned media review exchange. Fixture results carry their own model identity. */
final class VisionQuality {
    static final String SCHEMA = "vision-quality-1";
    static final String FAKE_MODEL = "local-fixture-vision-1";

    enum Kind { IMAGE, VIDEO, FINAL }

    record Input(Kind kind, String subject, String mediaSha256, String scriptSha256, String specSha256,
            List<Reference> references, String predecessorSha256, String contextSha256) {}

    record Evidence(String schema, String model, Input input, Review verdict, String reason,
            List<String> semanticChecksPending,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            com.aistudio.production.localworker.VisionTasks.Review operational) {
        Evidence(String schema, String model, Input input, Review verdict, String reason,
                List<String> semanticChecksPending) {
            this(schema, model, input, verdict, reason, semanticChecksPending, null);
        }

        String sha256() {
            return PlanningJson.encode(this).hash();
        }
    }

    record Adopted(long mediaOperationId,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            Long reviewOperationId, long policyGeneration, Evidence evidence) {}

    private VisionQuality() {}

    static Evidence fixture(Input input, byte[] media) {
        return fixture(input, media, false);
    }

    static Evidence fixture(Input input, byte[] media, boolean animation) {
        List<String> pending = switch (input.kind()) {
            case IMAGE -> List.of("CHARACTER_IDENTITY", "REFERENCE_MATCH", "UNWANTED_FACE_FEATURES", "DEFORMATION",
                    "SCENE_MATCH", "TEXT_OR_LOGOS", animation ? "LANDSCAPE_COMPOSITION" : "PORTRAIT_COMPOSITION");
            case VIDEO -> List.of("START_IMAGE_MATCH", "CHARACTER_AND_COLOR", "NATURAL_MOTION", "ACTION_MATCH",
                    "TEMPORAL_ARTIFACTS", "OBJECT_PERSISTENCE", "TRANSITIONS");
            case FINAL -> List.of("NARRATION_SYNC", "STATIC_GAPS", "PACE_AND_TRANSITIONS", "MUSIC_AND_FOLEY",
                    "ACTION_SOUND_SYNC", "NARRATION_INTELLIGIBILITY", "NO_VISIBLE_SUBTITLES_OR_LIP_SYNC");
        };
        if (!input.mediaSha256().equals(FixtureCatalog.sha256(media))) {
            return new Evidence(SCHEMA, FAKE_MODEL, input, Review.UNCERTAIN, "MEDIA_HASH_MISMATCH", pending);
        }
        boolean readable = input.kind() == Kind.IMAGE ? dimensions(media, animation) : mp4(media);
        return new Evidence(SCHEMA, FAKE_MODEL, input, readable ? Review.PASS : Review.REJECT,
                readable ? "FAKE_MEDIA_FIXTURE" : "INVALID_MEDIA_FIXTURE", pending);
    }

    private static boolean dimensions(byte[] bytes, boolean animation) {
        try {
            var image = ImageIO.read(new ByteArrayInputStream(bytes));
            return image != null && (animation ? image.getWidth() == 1280 && image.getHeight() == 720
                    : image.getHeight() > image.getWidth());
        } catch (IOException invalid) {
            return false;
        }
    }

    private static boolean mp4(byte[] bytes) {
        return bytes.length > 12 && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p';
    }
}
