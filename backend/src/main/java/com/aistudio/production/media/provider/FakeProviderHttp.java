package com.aistudio.production.media.provider;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import javax.imageio.ImageIO;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Offline stand-in for the Gemini TTS and fal queue endpoints, for local app end-to-end tests. It never opens a
 * socket: every reply is synthesized in memory (tone narration with pauses between script parts, Java2D stills and
 * green-screen sprites, a pre-rendered local clip for image-to-video). It is only wired when
 * {@code ai-studio.production.media.providers.fake-transport=true}; suppliers then mark lineage and evidence FAKE and
 * use placeholder credentials, so a real key is never read.
 */
public final class FakeProviderHttp implements ProviderHttp {
    static final String MEDIA_HOST = "fake.fal.media";
    private static final int TTS_RATE = 24_000;
    /** Observed Korean pace (S2 spike, about 6 chars/s); other scripts are read at about 12 chars/s. */
    private static final double HANGUL_CHARS_PER_SECOND = 6.0;
    private static final double OTHER_CHARS_PER_SECOND = 12.0;

    private record Job(String endpoint, JsonNode body) {}

    private final Map<String, String> queueApps;
    private final Path clip;
    private final JsonMapper json;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final List<String> requests = java.util.Collections.synchronizedList(new ArrayList<>());

    /** @param queueApps fal endpoint → approved queue application path; @param clip local MP4 used for I2V results */
    public FakeProviderHttp(Map<String, String> queueApps, Path clip, JsonMapper json) {
        this.queueApps = Map.copyOf(queueApps);
        this.clip = clip;
        this.json = json;
    }

    /** Requests seen, as "METHOD host/path" (for tests and the E2E report). */
    public List<String> requests() {
        return List.copyOf(requests);
    }

    @Override
    public Reply send(Call call) throws Indeterminate {
        String host = call.uri().getHost();
        String path = call.uri().getPath().substring(1);
        requests.add(call.method() + " " + host + "/" + path);
        try {
            if ("generativelanguage.googleapis.com".equals(host) && "POST".equals(call.method())) {
                return ok(tts(json.readTree(call.body())));
            }
            if ("queue.fal.run".equals(host) && "POST".equals(call.method()) && queueApps.containsKey(path)) {
                String id = UUID.randomUUID().toString();
                jobs.put(id, new Job(path, json.readTree(call.body())));
                String app = queueApps.get(path);
                return ok(json.writeValueAsBytes(Map.of("request_id", id,
                        "status_url", "https://queue.fal.run/" + app + "/requests/" + id + "/status",
                        "response_url", "https://queue.fal.run/" + app + "/requests/" + id)));
            }
            if ("queue.fal.run".equals(host) && "GET".equals(call.method())) {
                String[] parts = path.split("/");
                boolean status = path.endsWith("/status");
                String id = parts[parts.length - (status ? 2 : 1)];
                Job job = jobs.get(id);
                if (job == null) {
                    return new Reply(404, "application/json", "{}".getBytes(StandardCharsets.UTF_8));
                }
                return ok(status ? json.writeValueAsBytes(Map.of("status", "COMPLETED")) : result(id, job));
            }
            if (MEDIA_HOST.equals(host) && "GET".equals(call.method())) {
                String name = path.substring(path.lastIndexOf('/') + 1);
                String id = name.substring(0, name.lastIndexOf('.'));
                Job job = jobs.get(id);
                if (job == null) {
                    return new Reply(404, "text/plain", new byte[0]);
                }
                return new Reply(200, name.endsWith(".mp4") ? "video/mp4" : "image/png",
                        name.endsWith(".mp4") ? Files.readAllBytes(clip(job.body())) : image(job.body()));
            }
        } catch (IOException | RuntimeException e) {
            throw new Indeterminate("Fake supplier could not answer", e);
        }
        return new Reply(404, "application/json", "{}".getBytes(StandardCharsets.UTF_8));
    }

    /** A directory holds one clip per requested length (`5s.mp4`, `10s.mp4`); a file is used for every length. */
    private Path clip(JsonNode body) {
        return Files.isDirectory(clip) ? clip.resolve(body.path("duration").asString("5") + "s.mp4") : clip;
    }

    private byte[] result(String id, Job job) {
        if (job.body().has("image_url")) {
            int seconds = Integer.parseInt(job.body().path("duration").asString("5"));
            return json.writeValueAsBytes(Map.of("video", Map.of("url", "https://" + MEDIA_HOST + "/" + id + ".mp4",
                    "content_type", "video/mp4", "width", 720, "height", 1280, "fps", 30, "duration", seconds),
                    "seed", 7));
        }
        JsonNode size = job.body().path("image_size");
        return json.writeValueAsBytes(Map.of("images", List.of(Map.of("url", "https://" + MEDIA_HOST + "/" + id + ".png",
                "width", size.path("width").asInt(), "height", size.path("height").asInt(), "content_type", "image/png")),
                "seed", job.body().path("seed").asLong(), "has_nsfw_concepts", List.of(false)));
    }

    /** Speech-like tone per script part, sized by text length, with a clear pause between parts. */
    private byte[] tts(JsonNode body) throws IOException {
        List<String> texts = new ArrayList<>();
        int inputBytes = 0;
        for (JsonNode part : body.path("input").path(0).path("content")) {
            texts.add(part.path("text").asString(""));
            inputBytes += part.path("text").asString("").getBytes(StandardCharsets.UTF_8).length;
        }
        int pause = TTS_RATE * 6 / 10;
        List<Short> samples = new ArrayList<>();
        for (int p = 0; p < texts.size(); p++) {
            String text = texts.get(p);
            long hangul = text.codePoints().filter(c -> c >= 0xAC00 && c <= 0xD7A3).count();
            double pace = hangul * 2 > text.codePointCount(0, text.length()) ? HANGUL_CHARS_PER_SECOND
                    : OTHER_CHARS_PER_SECOND;
            int length = (int) (TTS_RATE * Math.max(1.5, text.codePointCount(0, text.length()) / pace));
            for (int i = 0; i < length; i++) {
                double t = (double) i / TTS_RATE;
                double syllable = 0.55 + 0.45 * Math.sin(2 * Math.PI * 4 * t);
                samples.add((short) (7000 * syllable * Math.sin(2 * Math.PI * (180 + 20 * p) * t)));
            }
            if (p < texts.size() - 1) {
                for (int i = 0; i < pause; i++) {
                    samples.add((short) 0);
                }
            }
        }
        ByteBuffer wav = ByteBuffer.allocate(44 + samples.size() * 2).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + samples.size() * 2)
                .put("WAVE".getBytes(StandardCharsets.US_ASCII)).put("fmt ".getBytes(StandardCharsets.US_ASCII))
                .putInt(16).putShort((short) 1).putShort((short) 1).putInt(TTS_RATE).putInt(TTS_RATE * 2)
                .putShort((short) 2).putShort((short) 16).put("data".getBytes(StandardCharsets.US_ASCII))
                .putInt(samples.size() * 2);
        samples.forEach(wav::putShort);
        int seconds = samples.size() / TTS_RATE;
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("status", "completed");
        reply.put("usage", Map.of("total_input_tokens", inputBytes / 3 + 20, "total_output_tokens", seconds * 25,
                "total_thought_tokens", 0));
        reply.put("steps", List.of(Map.of("type", "model_output", "content", List.of(Map.of("type", "audio",
                "mime_type", "audio/wav", "data", java.util.Base64.getEncoder().encodeToString(wav.array()))))));
        reply.put("object", "interaction");
        return json.writeValueAsBytes(reply);
    }

    /** Still or green-screen sprite: a simple character whose colour and pose follow the prompt hash. */
    private static byte[] image(JsonNode body) throws IOException {
        int w = body.path("image_size").path("width").asInt(720);
        int h = body.path("image_size").path("height").asInt(1280);
        String prompt = body.path("prompt").asString("");
        boolean sprite = prompt.contains("#00FF00");
        int hash = prompt.hashCode();
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        if (sprite) {
            g.setColor(new Color(0, 255, 0));
            g.fillRect(0, 0, w, h);
        } else {
            float hue = (hash & 0xff) / 255f;
            for (int y = 0; y < h; y += 8) {
                g.setColor(Color.getHSBColor(hue, 0.45f, 0.25f + 0.5f * y / h));
                g.fillRect(0, y, w, 8);
            }
            g.setColor(Color.getHSBColor(hue + 0.5f, 0.3f, 0.9f));
            for (int i = 0; i < 40; i++) {
                int x = Math.floorMod(hash * (i + 7), w);
                int y = Math.floorMod(hash * (i + 13) / 3, h / 2);
                g.fillOval(x, y, 4, 4);
            }
        }
        int cx = w / 2;
        int cy = (int) (h * 0.58);
        g.setColor(new Color(250, 248, 240));
        g.fillOval(cx - 150, cy - 170, 300, 300);
        g.setColor(Color.DARK_GRAY);
        g.setStroke(new BasicStroke(8));
        int eye = Math.floorMod(hash, 3) * 12;
        g.fillOval(cx - 70, cy - 60 + eye, 30, 40);
        g.fillOval(cx + 40, cy - 60 + eye, 30, 40);
        g.drawArc(cx - 50, cy + 10, 100, 50, 200, 140);
        g.dispose();
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static Reply ok(byte[] body) {
        return new Reply(200, "application/json", body);
    }
}
