package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

import com.aistudio.production.cost.EffectAttemptService.Review;
import com.aistudio.production.media.product.VisionQuality.Kind;
import com.aistudio.production.contract.PlanningJson;

class VisionQualityTest {
    @Test
    void bindsFixtureVerdictsToMediaAndLeavesSemanticChecksPending() throws IOException {
        var png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 8, BufferedImage.TYPE_INT_RGB), "png", png);
        byte[] image = png.toByteArray();
        var input = input(Kind.IMAGE, image, "");
        var verdict = VisionQuality.fixture(input, image);
        assertThat(verdict.verdict()).isEqualTo(Review.PASS);
        assertThat(verdict.semanticChecksPending()).contains("CHARACTER_IDENTITY", "REFERENCE_MATCH");
        assertThat(VisionQuality.fixture(input, new byte[] {1}).verdict()).isEqualTo(Review.UNCERTAIN);

        byte[] corrupt = new byte[] {1, 2, 3};
        assertThat(VisionQuality.fixture(input(Kind.IMAGE, corrupt, ""), corrupt).verdict()).isEqualTo(Review.REJECT);
        assertThat(VisionQuality.fixture(input(Kind.VIDEO, corrupt, input.mediaSha256()), corrupt).verdict())
                .isEqualTo(Review.REJECT);
    }

    @Test
    void videoEvidenceChangesWhenItsStartImageChanges() {
        byte[] header = new byte[] {0, 0, 0, 16, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 0, 0};
        var first = VisionQuality.fixture(input(Kind.VIDEO, header, "image-a"), header);
        var second = VisionQuality.fixture(input(Kind.VIDEO, header, "image-b"), header);
        assertThat(first.verdict()).isEqualTo(Review.PASS);
        assertThat(first.sha256()).isNotEqualTo(second.sha256());
        assertThat(first.semanticChecksPending()).contains("START_IMAGE_MATCH", "TEMPORAL_ARTIFACTS");
    }

    @Test
    void aFrozenPlanWithoutQualityKeepsItsOriginalEncoding() {
        var plan = new AttemptRender.Plan(1, "script", "spec", "timeline", 30, "tts:script", "pcm",
                List.of(), Map.of(), List.of());
        var old = PlanningJson.encode(Map.of("schemaVersion", 1, "scriptSha256", "script", "specSha256", "spec",
                "shotPlanSha256", "timeline", "frames", 30, "narrationTarget", "tts:script", "pcmSha256", "pcm",
                "silences", List.of(), "segmentsMs", Map.of(), "shots", List.of()));
        assertThat(PlanningJson.encode(plan)).isEqualTo(old);
    }

    private static VisionQuality.Input input(Kind kind, byte[] media, String predecessor) {
        return new VisionQuality.Input(kind, "shot", FixtureCatalog.sha256(media), "script", "spec",
                List.of(), predecessor, "timeline");
    }
}
