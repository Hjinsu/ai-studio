package com.aistudio.production.media.product;

import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import javax.imageio.ImageIO;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.MediaEffectPort.Payload;
import com.aistudio.production.contract.MediaProcessRunner.Purpose;
import com.aistudio.production.contract.MediaProcessRunner.Scratch;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionSpec.Shot;
import com.aistudio.production.cost.EffectAttemptService.Observation;

import tools.jackson.databind.json.JsonMapper;

/**
 * Local stand-ins for every supplier of {@code v2-media-3}: tone narration, drawn start images, locally rendered moving
 * clips and reviews that pass. No network, account or model is involved; the amounts are bookkeeping only. Wired only by
 * {@code ai-studio.production.media.attempt-fake-suppliers}, off by default.
 */
final class FakeAttemptSuppliers implements AttemptMediaWork.Providers {
    private static final int RATE = 24_000;
    private static final int MS_PER_CHARACTER = 62;
    private static final int PAUSE_MS = 400;

    private final StageSupport support;
    private final JsonMapper json;
    /** What this process already produced; a repeated query delivers the same files again. */
    private final Map<Long, Supplier<Observation>> produced = new ConcurrentHashMap<>();

    FakeAttemptSuppliers(StageSupport support, JsonMapper json) {
        this.support = support;
        this.json = json;
    }

    @Override
    public String reviewer() {
        return "fake-vision-1";
    }

    @Override
    public Observation narrate(AttemptMediaWork.Job job, Script script, String scriptHash) {
        return deliver(job, () -> AttemptBundles.narration(speech(script), script, scriptHash, rights()));
    }

    @Override
    public Observation image(AttemptMediaWork.Job job, Shot shot, List<String> referenceSha256) {
        return deliver(job, () -> AttemptBundles.image(draw(shot), "image/png", Map.of("shot", shot.id(), "references",
                referenceSha256), rights()));
    }

    @Override
    public Observation clip(AttemptMediaWork.Job job, Shot shot, byte[] startImage, int seconds) {
        return deliver(job, () -> {
            var context = job.context();
            var tools = MediaTools.open(support.runner(), new Scratch(context.owner().requestId(), job.itemId(),
                    context.attemptNo()), context.cancelled());
            tools.write("start.png", startImage);
            tools.write("subject.png", subject(shot));
            tools.ffmpeg(Purpose.RENDER, List.of("-hide_banner", "-loop", "1", "-framerate", "30", "-t",
                    Integer.toString(seconds), "-i", "start.png", "-loop", "1", "-framerate", "30", "-t",
                    Integer.toString(seconds), "-i", "subject.png", "-filter_complex",
                    "[0:v]scale=1080:1920,setsar=1[bg];[bg][1:v]overlay=x='235+110*(1+sin(t*2.4))':y='760+160*sin(t*2)'"
                            + ":eval=frame,format=yuv420p[out]", "-map", "[out]", "-frames:v", Integer.toString(seconds * 30),
                    "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-r", "30", "clip.mp4"));
            byte[] clip = tools.read("clip.mp4", 16L * 1024 * 1024);
            return AttemptBundles.clip(tools, new RealComposer(tools, json), clip, Map.of("shot", shot.id(), "seconds",
                    seconds), rights());
        });
    }

    @Override
    public Observation review(long operationId, String subject, String resultSha256) {
        return new Observation.Executed("local-review-" + operationId, "COMPLETED", "PASS",
                CanonicalJson.sha256(Map.of("subject", subject, "result", resultSha256)), null, proof(operationId),
                "local fake review");
    }

    @Override
    public Observation poll(long operationId) {
        var again = produced.get(operationId);
        return again == null ? new Observation.Unknown(null, "NOT_HELD") : again.get();
    }

    private Observation deliver(AttemptMediaWork.Job job, Supplier<List<Payload>> files) {
        Supplier<Observation> result = () -> new Observation.Produced("local-" + job.operationId(), "COMPLETED", null,
                proof(job.operationId()), "local fake supplier", files.get());
        produced.put(job.operationId(), result);
        return result.get();
    }

    private static String proof(long operationId) {
        return CanonicalJson.sha256(Map.of("fake", operationId));
    }

    private static FixtureCatalog.Rights rights() {
        return new FixtureCatalog.Rights("Generated locally for a fake production run", "AI_STUDIO_FAKE", "test output",
                "local", "ai-studio", Instant.now().toString(), true, true, false, "Not for publication");
    }

    /** One tone per segment, as long as its text is spoken, with a silence between segments. */
    private static byte[] speech(Script script) {
        int total = 0;
        for (var segment : script.segments()) {
            total += samples(segment.narration().length() * MS_PER_CHARACTER) + samples(PAUSE_MS);
        }
        short[] pcm = new short[total - samples(PAUSE_MS)];
        int at = 0;
        for (int i = 0; i < script.segments().size(); i++) {
            int length = samples(script.segments().get(i).narration().length() * MS_PER_CHARACTER);
            double pitch = 170 + 15 * (i % 4);
            for (int s = 0; s < length; s++) {
                double syllable = 0.75 + 0.25 * Math.sin(2 * Math.PI * 4 * s / RATE);
                pcm[at + s] = (short) (9000 * syllable * Math.sin(2 * Math.PI * pitch * s / RATE));
            }
            at += length + samples(PAUSE_MS);
        }
        return new Wav(RATE, 1, pcm).encode();
    }

    private static int samples(int ms) {
        return RATE / 1000 * ms;
    }

    private static byte[] draw(Shot shot) {
        var image = new BufferedImage(1080, 1920, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        int hue = shot.imagePrompt().hashCode();
        g.setPaint(new GradientPaint(0, 0, new Color(hue & 0x3F3F7F), 1080, 1920, new Color(0x404040 | (hue >>> 8 & 0x7F7F7F))));
        g.fillRect(0, 0, 1080, 1920);
        g.setColor(new Color(255, 255, 255, 90));
        for (int square = 0; square < 24 * 43; square++) { // a still texture the moving subject is measured against
            if ((square % 24 + square / 24) % 2 == 0) {
                g.fillRect(square % 24 * 45, square / 24 * 45, 45, 45);
            }
        }
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 64));
        g.drawString("FAKE " + shot.id(), 80, 300);
        g.dispose();
        return png(image);
    }

    private static byte[] subject(Shot shot) {
        var image = new BufferedImage(300, 300, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setColor(new Color(0xFFFFC040, true));
        g.fillOval(10, 10, 280, 280);
        g.setColor(new Color(0xFF203060, true));
        for (int i = 0; i < 25; i++) {
            if (i % 2 == 0) {
                g.fillRect(i % 5 * 60, i / 5 * 60, 60, 60);
            }
        }
        g.dispose();
        return png(image);
    }

    private static byte[] png(BufferedImage image) {
        try {
            var out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
