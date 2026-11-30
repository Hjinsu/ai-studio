package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aistudio.production.contract.MediaEffectPort.ExecutionProof;
import com.aistudio.production.contract.MediaEffectPort.Payload;
import com.aistudio.production.contract.MediaEffectPort.ProviderResult;
import com.aistudio.production.contract.MediaProcessRunner.Scratch;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.ProductionMediaSupplier;
import com.aistudio.production.media.storage.MediaMetadata;

class RealBundlesTest {
    static final String RIGHTS = "{\"source\":\"fal:x\",\"provider\":\"fal\",\"license\":\"terms\",\"evidenceRef\":\"ref\","
            + "\"verifiedBy\":\"op\",\"verifiedAt\":\"2026-11-28T00:00:00Z\",\"commercialUse\":true,\"publish\":true,"
            + "\"redistribution\":false,\"conditions\":\"\"}";
    static final ExecutionProof PROOF = new ExecutionProof("req", "res", new BigDecimal("0.01"), "USD", "evidence");

    @TempDir
    Path temp;

    /** Scripted supplier: returns one completed result and counts calls. */
    static final class Fixed implements ProductionMediaSupplier {
        final Output output;
        final ProviderResult result;
        final AtomicInteger submits = new AtomicInteger();

        Fixed(Output output, ProviderResult result) {
            this.output = output;
            this.result = result;
        }

        @Override
        public Capability capability() {
            return new Capability("fal", "sku", output, output != Output.NARRATION, false, 5000, 720, 1280);
        }

        @Override
        public Submission submit(Permit permit, String canonicalInput) {
            submits.incrementAndGet();
            return new Completed(result);
        }

        @Override
        public Observation poll(JobId job) {
            return new Observation(JobState.SUCCEEDED, null);
        }

        @Override
        public ProviderResult retrieve(JobId job, RecoveryCharge charge, boolean evidenceOnly) {
            return result;
        }
    }

    static Payload source(Role role, String mime, byte[] bytes) {
        return new Payload(role, mime, bytes.length, "{\"schemaVersion\":1,\"mode\":\"REAL\"}", RIGHTS,
                () -> new ByteArrayInputStream(bytes));
    }

    /** 24 kHz mono speech stand-in: four tone bursts separated by clear pauses. */
    static byte[] narrationWav() {
        int rate = 24_000;
        int[] burstsMs = {9_000, 11_000, 12_000, 10_000};
        int pauseMs = 600;
        List<Short> samples = new ArrayList<>();
        for (int b = 0; b < burstsMs.length; b++) {
            for (int i = 0; i < burstsMs[b] * rate / 1000; i++) {
                samples.add((short) (9000 * Math.sin(2 * Math.PI * 200 * i / rate)));
            }
            if (b < burstsMs.length - 1) {
                for (int i = 0; i < pauseMs * rate / 1000; i++) {
                    samples.add((short) 0);
                }
            }
        }
        short[] pcm = new short[samples.size()];
        for (int i = 0; i < pcm.length; i++) {
            pcm[i] = samples.get(i);
        }
        return new Wav(rate, 1, pcm).encode();
    }

    @Test
    void narrationBecomesPcmAndWholeScriptAlignmentAtThePauses() {
        byte[] wav = narrationWav();
        var supplier = new Fixed(ProductionMediaSupplier.Output.NARRATION,
                new ProviderResult(PROOF, List.of(source(Role.SOURCE_AUDIO, "audio/wav", wav))));
        var parts = List.of(Map.entry("seg-1", "가".repeat(90)), Map.entry("seg-2", "나".repeat(110)),
                Map.entry("seg-3", "다".repeat(120)), Map.entry("seg-4", "라".repeat(100)));
        AtomicReference<String> failure = new AtomicReference<>();
        var bundles = new RealBundles(supplier, parts, 0, null, ProductTestKit.JSON, failure::set);
        var result = ((ProductionMediaSupplier.Completed) bundles.submit(null, "{}")).result();
        assertThat(failure.get()).isNull();
        assertThat(supplier.submits).hasValue(1);
        assertThat(result.payloads()).extracting(Payload::role)
                .containsExactly(Role.SOURCE_AUDIO, Role.PCM_AUDIO, Role.ALIGNMENT);
        result.payloads().forEach(p -> MediaMetadata.require(p, ProductTestKit.JSON));
        var alignment = ProductTestKit.JSON.readValue(read(result.payloads().get(2)), ScriptAlignment.class);
        assertThat(alignment.sampleRate()).isEqualTo(48_000);
        assertThat(alignment.estimatedBoundaries()).isZero();
        var ms = alignment.millis();
        // pauses are centred at 9.3 s, 20.9 s and 33.5 s of the narration
        assertThat(ms.get("seg-2")[0]).isBetween(9_000, 9_600);
        assertThat(ms.get("seg-3")[0]).isBetween(20_600, 21_200);
        assertThat(ms.get("seg-4")[0]).isBetween(33_200, 33_800);
        assertThat(alignment.durationMs()).isBetween(43_700, 43_900);
        var pcm = Wav.parse(read(result.payloads().get(1)));
        assertThat(pcm.sampleRate()).isEqualTo(48_000);
        assertThat(pcm.channels()).isEqualTo(1);
    }

    @Test
    void unusableResultSettlesWithoutPayloadsAndIsNotResent() {
        var supplier = new Fixed(ProductionMediaSupplier.Output.NARRATION,
                new ProviderResult(PROOF, List.of(source(Role.SOURCE_AUDIO, "audio/wav", new byte[] {1, 2, 3}))));
        AtomicReference<String> failure = new AtomicReference<>();
        var bundles = new RealBundles(supplier, List.of(Map.entry("seg-1", "x")), 0, null, ProductTestKit.JSON,
                failure::set);
        var result = bundles.retrieve(new ProductionMediaSupplier.JobId("fal", "id"), null, false);
        assertThat(result.payloads()).isEmpty();
        assertThat(result.proof()).isEqualTo(PROOF);
        assertThat(failure.get()).isEqualTo("MEDIA_AUDIO_INVALID");
        assertThat(supplier.submits).hasValue(0);
    }

    @Test
    void imageIsNormalizedWithSourceRightsAndParentHash() throws Exception {
        BufferedImage image = new BufferedImage(720, 1280, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillRect(0, 0, 720, 1280);
        g.dispose();
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        byte[] png = out.toByteArray();
        var supplier = new Fixed(ProductionMediaSupplier.Output.IMAGE,
                new ProviderResult(PROOF, List.of(source(Role.SOURCE_IMAGE, "image/png", png))));
        var bundles = new RealBundles(supplier, List.of(), 0, null, ProductTestKit.JSON, code -> {});
        var result = bundles.retrieve(new ProductionMediaSupplier.JobId("fal", "id"), null, false);
        assertThat(result.payloads()).extracting(Payload::role).containsExactly(Role.SOURCE_IMAGE, Role.NORMALIZED_IMAGE);
        var normalized = result.payloads().get(1);
        MediaMetadata.require(normalized, ProductTestKit.JSON);
        assertThat(ProductTestKit.JSON.readTree(normalized.rightsJson()).path("parents").path(0).path("sha256").asString())
                .isEqualTo(FixtureCatalog.sha256(png));
        assertThat(ProductTestKit.JSON.readTree(normalized.lineageJson()).path("normalizer").asString())
                .isEqualTo(EffectStages.IMAGE_NORMALIZER);
    }

    @Test
    void supplierClipIsNormalizedSilentAndLengthChecked() throws Exception {
        String dir = System.getenv("AI_STUDIO_TEST_FFMPEG_DIR");
        assumeTrue(dir != null, "real FFmpeg media environment not configured");
        Path clip = temp.resolve("wan.mp4");
        Process p = new ProcessBuilder(Path.of(dir, "ffmpeg.exe").toString(), "-nostdin", "-v", "error", "-y",
                "-f", "lavfi", "-i", "testsrc2=s=720x1280:r=30:d=5", "-f", "lavfi", "-i", "sine=f=1000:d=5",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", clip.toString()).inheritIO().start();
        assertThat(p.waitFor(2, TimeUnit.MINUTES)).isTrue();
        byte[] mp4 = Files.readAllBytes(clip);
        var runner = ProductTestKit.directRunner(Path.of(dir), Files.createDirectories(temp.resolve("scratch")));
        var supplier = new Fixed(ProductionMediaSupplier.Output.IMAGE_TO_VIDEO,
                new ProviderResult(PROOF, List.of(source(Role.SOURCE_VIDEO, "video/mp4", mp4))));
        var bundles = new RealBundles(supplier, List.of(), 5000,
                () -> MediaTools.open(runner, new Scratch(1, 2, 1), () -> false), ProductTestKit.JSON, code -> {});
        var result = bundles.retrieve(new ProductionMediaSupplier.JobId("fal", "id"), null, false);
        assertThat(result.payloads()).extracting(Payload::role).containsExactly(Role.SOURCE_VIDEO, Role.NORMALIZED_VIDEO);
        Path normalized = temp.resolve("normalized.mp4");
        Files.write(normalized, read(result.payloads().get(1)));
        Process probe = new ProcessBuilder(Path.of(dir, "ffprobe.exe").toString(), "-v", "error", "-show_entries",
                "stream=codec_type,width,height,r_frame_rate", "-of", "csv=p=0", normalized.toString())
                .redirectErrorStream(true).start();
        String streams = new String(probe.getInputStream().readAllBytes()).trim();
        assertThat(streams).isEqualTo("video,1080,1920,30/1");

        AtomicReference<String> failure = new AtomicReference<>();
        var wrongLength = new RealBundles(supplier, List.of(), 10_000,
                () -> MediaTools.open(runner, new Scratch(1, 3, 1), () -> false), ProductTestKit.JSON, failure::set);
        assertThat(wrongLength.retrieve(new ProductionMediaSupplier.JobId("fal", "id"), null, false).payloads()).isEmpty();
        assertThat(failure.get()).isEqualTo("MEDIA_VIDEO_INVALID");
    }

    private static byte[] read(Payload payload) {
        try (var in = payload.content().open()) {
            return in.readAllBytes();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
