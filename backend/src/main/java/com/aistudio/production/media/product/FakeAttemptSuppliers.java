package com.aistudio.production.media.product;

import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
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
import com.aistudio.production.contract.ProductionSpec.Reference;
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
    /** Largest area the motion check still reads as one subject in front of a still background. */
    private static final int SUBJECT_WIDTH = 300;
    private static final int SUBJECT_HEIGHT = 480;

    private final StageSupport support;
    private final JsonMapper json;
    private final CharacterReferences library;
    /** What this process already produced; a repeated query delivers the same files again. */
    private final Map<Long, Supplier<Observation>> produced = new ConcurrentHashMap<>();

    FakeAttemptSuppliers(StageSupport support, JsonMapper json, CharacterReferences library) {
        this.support = support;
        this.json = json;
        this.library = library;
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
    public Observation image(AttemptMediaWork.Job job, Shot shot, List<Reference> references) {
        BufferedImage characters = characters(references);
        if (shot.action() != null) {
            return deliver(job, () -> AttemptBundles.animationImage(png(draw(shot, characters)),
                    Map.of("shot", shot.id(), "references", references), rights()));
        }
        return deliver(job, () -> AttemptBundles.image(png(draw(shot, characters)), "image/png",
                Map.of("shot", shot.id(), "references", references), rights()));
    }

    /**
     * A character clip moves the same reference file from where the start image shows it, over the same background, so
     * its first frame is the start image.
     */
    @Override
    public Observation clip(AttemptMediaWork.Job job, Shot shot, byte[] startImage, int seconds,
            List<Reference> references) {
        BufferedImage characters = characters(references);
        return deliver(job, () -> {
            var context = job.context();
            var tools = MediaTools.open(support.runner(), new Scratch(context.owner().requestId(), job.itemId(),
                    context.attemptNo()), context.cancelled());
            tools.write("start.png", characters == null ? startImage : png(draw(shot, null)));
            tools.write("subject.png", png(characters == null ? subject() : characters));
            // V2-05C: "X drops a <thing> onto a <surface>" is drawn as a fall that lands and stays: still, a fall
            // from 35% of the clip, then still again. Any other description keeps the continuous V2-05B motion.
            String overlay = dropped(shot)
                    ? "overlay=x='235':y='if(lt(t," + fall(seconds, 0) + "),560,if(lt(t," + fall(seconds, 1)
                            + "),560+(t-" + fall(seconds, 0) + ")*600,1010))'"
                    : "overlay=x='235+110*(1+sin(t*2.4))':y='760+160*sin(t*2)'";
            boolean animation = shot.action() != null;
            String graph = animation
                    ? "[0:v]setsar=1[bg];[1:v]scale=270:180[actor];[bg][actor]"
                            + (dropped(shot) ? "overlay=x=280:y='if(lt(t," + fall(seconds, 0)
                                    + "),210,min(379,210+(t-" + fall(seconds, 0) + ")*225))'"
                                    : "overlay=x='408+130*sin(t*2.4)':y='285+60*sin(t*2)'")
                    : "[0:v]scale=1080:1920,setsar=1[bg];[bg][1:v]" + overlay;
            tools.ffmpeg(Purpose.RENDER, List.of("-hide_banner", "-loop", "1", "-framerate", "30", "-t",
                    Integer.toString(seconds), "-i", "start.png", "-loop", "1", "-framerate", "30", "-t",
                    Integer.toString(seconds), "-i", "subject.png", "-filter_complex",
                    graph
                            + ":eval=frame,format=yuv420p[out]", "-map", "[out]", "-frames:v", Integer.toString(seconds * 30),
                    "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-r", "30", "clip.mp4"));
            byte[] clip = tools.read("clip.mp4", 16L * 1024 * 1024);
            if (animation) {
                return AttemptBundles.animationClip(tools, clip, Map.of("shot", shot.id()), rights(), seconds * 30, json);
            }
            return AttemptBundles.copyClip(tools, clip, Map.of("shot", shot.id(), "seconds",
                    seconds, "references", references), rights());
        });
    }

    static boolean dropped(Shot shot) {
        return shot.videoPrompt() != null && shot.videoPrompt().toLowerCase(java.util.Locale.ROOT).contains(" drops ");
    }

    /**
     * Start (0) and landing (1) of the drawn fall in seconds: from 35% of the clip, 0.75 s at 600 px/s, slow enough
     * for the motion probe to follow the texture at 30 fps.
     */
    static String fall(int seconds, int edge) {
        double start = Math.round(seconds * 0.35 * 30) / 30.0;
        return String.format(java.util.Locale.ROOT, "%.4f", edge == 0 ? start : start + 0.75);
    }

    /** The unchanged reference pictures side by side, only scaled into the moving area; null without a character. */
    private BufferedImage characters(List<Reference> references) {
        if (references.isEmpty()) {
            return null;
        }
        List<BufferedImage> pictures = references.stream().map(reference -> {
            try {
                BufferedImage picture = ImageIO.read(new ByteArrayInputStream(library.read(reference)));
                if (picture == null) {
                    throw new IOException("Not a picture: " + reference.file());
                }
                return picture;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }).toList();
        double ratio = pictures.stream().mapToDouble(p -> (double) p.getWidth() / p.getHeight()).sum();
        int height = (int) Math.min(SUBJECT_HEIGHT, SUBJECT_WIDTH / ratio);
        var subject = new BufferedImage((int) Math.ceil(height * ratio), height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = subject.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        double x = 0;
        for (BufferedImage picture : pictures) {
            double width = (double) picture.getWidth() / picture.getHeight() * height;
            g.drawImage(picture, (int) x, 0, (int) Math.round(width), height, null);
            x += width;
        }
        g.dispose();
        return subject;
    }

    @Override
    public Observation review(long operationId, String subject, String resultSha256) {
        throw new IllegalStateException("Fixture Vision requires stored media");
    }

    Observation review(long operationId, VisionQuality.Evidence evidence) {
        return new Observation.Executed("local-review-" + operationId, "COMPLETED", evidence.verdict().name(),
                evidence.sha256(), null, proof(operationId), evidence.reason());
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

    private static BufferedImage draw(Shot shot, BufferedImage characters) {
        var image = new BufferedImage(shot.action() == null ? 1080 : 1280, shot.action() == null ? 1920 : 720,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        int hue = shot.imagePrompt().hashCode();
        g.setPaint(new GradientPaint(0, 0, new Color(hue & 0x3F3F7F), 1080, 1920, new Color(0x404040 | (hue >>> 8 & 0x7F7F7F))));
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        g.setColor(new Color(255, 255, 255, 90));
        for (int square = 0; square < 24 * 43; square++) { // a still texture the moving subject is measured against
            if ((square % 24 + square / 24) % 2 == 0) {
                g.fillRect(square % 24 * 45, square / 24 * 45, 45, 45);
            }
        }
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 64));
        g.drawString("FAKE " + shot.id(), 80, 300);
        if (characters != null) {
            if (shot.action() != null) {
                g.drawImage(characters, dropped(shot) ? 280 : 408, dropped(shot) ? 210 : 285, 270, 180, null);
            } else {
                g.drawImage(characters, 345, 760, null);
            } // where the clip's movement begins
        }
        g.dispose();
        return image;
    }

    private static BufferedImage subject() {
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
        return image;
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
