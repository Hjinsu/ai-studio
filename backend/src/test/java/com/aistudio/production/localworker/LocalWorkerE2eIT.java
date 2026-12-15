package com.aistudio.production.localworker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.aistudio.ApiTestSupport;
import com.aistudio.TestDatabases;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.budget.BudgetControlService;
import com.aistudio.budget.BudgetPolicyService;
import com.aistudio.channel.ChannelService;
import com.aistudio.channel.ChannelSettings;
import com.aistudio.production.contract.MediaProcessRunner;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.discovery.DiscoveryFixtures;
import com.aistudio.production.execution.ProductionExecutor;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.stage.fake.FakeWorkerAuthor;
import com.aistudio.production.stage.fake.PlanningFixtures;
import com.aistudio.security.AdminAccountService;
import com.aistudio.security.AdminPrincipal;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * V2-05C: one FAKE v2-media-3 request goes from the production start to a playable MP4 with nobody running a Worker
 * step. The backend starts the real local Worker process, which runs the fake Claude and Codex CLI as children and
 * publishes their files; the backend adopts them over the authenticated loopback API, then the app executor makes the
 * media. No subscription CLI and no paid call exists in this path. The media part needs AI_STUDIO_TEST_FFMPEG_DIR.
 */
@Tag("integration")
@SpringBootTest(properties = {
        "ai-studio.production.executor.enabled=true",
        "ai-studio.production.executor.auto-start=false",
        "ai-studio.production.executor.recovery-recheck=PT1H",
        "ai-studio.production.planning-enabled=true",
        "ai-studio.production.media.enabled=true",
        "ai-studio.production.media.attempt-pipeline-enabled=true",
        "ai-studio.production.media.attempt-fake-suppliers=true",
        "ai-studio.production.media.daily-request-limit=9",
        "ai-studio.local-worker.enabled=true",
        "ai-studio.local-worker.mode=FAKE",
        "ai-studio.local-worker.poll=PT0.5S" })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(LocalWorkerE2eIT.Fakes.class)
class LocalWorkerE2eIT {
    private static final String PATH = "/api/v1/production-requests";
    private static final List<ProductionSpec.View> VIEWS = List.of(ProductionSpec.View.FRONT,
            ProductionSpec.View.FRONT_THREE_QUARTER, ProductionSpec.View.SIDE, ProductionSpec.View.BACK);
    private static final String FFMPEG = System.getenv("AI_STUDIO_TEST_FFMPEG_DIR");
    private static final TestDatabases.TestDatabase DB = TestDatabases.create();
    private static final String APP_USER = "it_local_worker_" + ProcessHandle.current().pid();
    private static final String APP_PASSWORD = java.util.UUID.randomUUID().toString();

    static {
        DB.provisionProductionAccount(APP_USER, APP_PASSWORD);
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws IOException {
        DB.register(registry);
        registry.add("spring.datasource.username", () -> APP_USER);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.user", () -> DB.server().user());
        registry.add("spring.flyway.password", () -> DB.server().password());
        // resolved once: a supplier is called again for every bean that reads the property
        storage = temp("ai-studio-lw-media-");
        String media = storage.toString();
        String documents = documents();
        registry.add("ai-studio.production.media.storage-root", () -> media);
        registry.add("ai-studio.production.worker.exchange-root", () -> exchange().toString());
        registry.add("ai-studio.production.research.verified-documents-root", () -> documents);
        String sounds = library().toString();
        registry.add("ai-studio.production.media.audio-library-root", () -> sounds);
        Path characters = temp("ai-studio-lw-characters-");
        List<Map<String, Object>> entries = new ArrayList<>();
        for (ProductionSpec.View view : VIEWS) {
            String file = "standin/1.0/" + view.name().toLowerCase(java.util.Locale.ROOT) + ".png";
            byte[] picture = standIn(view);
            Files.createDirectories(characters.resolve(file).getParent());
            Files.write(characters.resolve(file), picture);
            entries.add(Map.of("characterId", "STANDIN", "version", "1.0", "view", view, "file", file, "sha256",
                    sha256(picture), "approved", true));
        }
        Files.writeString(characters.resolve("references.json"), JsonMapper.builder().build().writeValueAsString(
                Map.of("schemaVersion", 1, "references", entries)));
        registry.add("ai-studio.production.media.character-reference-root", characters::toString);
    }

    private static Path exchange;
    private static Path storage;

    private static synchronized Path exchange() {
        if (exchange == null) {
            exchange = temp("ai-studio-lw-exchange-");
        }
        return exchange;
    }

    private static Path temp(String prefix) {
        try {
            return Files.createTempDirectory(prefix).toRealPath();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Test sounds: one frequency per sound so the final audio shows which one played where. */
    record TestSound(String id, String category, double hz, String material, double seconds) {}

    static final List<TestSound> SOUNDS = List.of(new TestSound("metal-clank", "FOLEY", 5000, "METAL", 0.6),
            new TestSound("paper-flop", "FOLEY", 7500, "PAPER", 0.6), new TestSound("wood-knock", "FOLEY", 2500, "WOOD", 0.6),
            new TestSound("glass-break", "SFX", 9000, "GLASS", 0.6), new TestSound("calm-bed", "BGM", 220, null, 6.0));
    static final int IMPACT = 4800;

    /** A rights-recorded library with sound-features-1: hits are silent for 0.1 s, then a decaying tone. */
    private static Path library() throws IOException {
        Path dir = temp("ai-studio-lw-sounds-");
        var json = JsonMapper.builder().build();
        List<Map<String, Object>> entries = new ArrayList<>();
        List<Map<String, Object>> features = new ArrayList<>();
        for (TestSound sound : SOUNDS) {
            int samples = (int) (sound.seconds() * 48_000);
            short[] pcm = new short[samples];
            for (int i = 0; i < samples; i++) {
                if (sound.material() == null) {
                    pcm[i] = (short) (Math.sin(2 * Math.PI * sound.hz() * i / 48_000) * 4000);
                } else if (i >= IMPACT) {
                    double t = (i - IMPACT) / 48_000.0;
                    pcm[i] = (short) (Math.sin(2 * Math.PI * sound.hz() * t) * 26_000 * Math.exp(-t * 9));
                }
            }
            byte[] wav = wav(pcm);
            String file = sound.id() + ".wav";
            Files.write(dir.resolve(file), wav);
            Map<String, Object> rights = new LinkedHashMap<>();
            rights.put("source", "local test synthesis");
            rights.put("provider", "ai-studio-test");
            rights.put("license", "CC0-1.0");
            rights.put("evidenceRef", "generated-in-test");
            rights.put("verifiedBy", "local-worker-e2e");
            rights.put("verifiedAt", "2026-12-03T00:00:00Z");
            rights.put("commercialUse", true);
            rights.put("publish", true);
            rights.put("redistribution", true);
            rights.put("conditions", "");
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", sound.id());
            entry.put("category", sound.category());
            entry.put("tags", List.of(sound.material() == null ? "calm" : "impact"));
            entry.put("mood", "calm");
            entry.put("durationMs", (int) (sound.seconds() * 1000));
            entry.put("loopable", false);
            entry.put("file", file);
            entry.put("sha256", sha256(wav));
            entry.put("bytes", wav.length);
            entry.put("sourceUrl", "https://example.org/test-sounds/" + sound.id());
            entry.put("editAllowed", true);
            entry.put("attribution", "");
            entry.put("rights", rights);
            entries.add(entry);
            if (sound.material() != null) {
                features.add(Map.of("sha256", sha256(wav), "actions", List.of("FALL_IMPACT", "HIT"), "materials",
                        List.of(sound.material()), "impactSample", IMPACT, "checkedBy", "local-worker-e2e"));
            }
        }
        Files.writeString(dir.resolve("library.json"), json.writeValueAsString(Map.of("schemaVersion", 1, "libraryId",
                "lw-test-sounds", "sounds", entries)));
        Files.writeString(dir.resolve("sound-features-1.json"), json.writeValueAsString(Map.of("schema",
                "sound-features-1", "sounds", features)));
        return dir;
    }

    private static byte[] wav(short[] pcm) {
        var out = java.nio.ByteBuffer.allocate(44 + pcm.length * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        out.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + pcm.length * 2)
                .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(48_000).putInt(96_000).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(pcm.length * 2);
        for (short value : pcm) {
            out.putShort(value);
        }
        return out.array();
    }

    /** The server-held copies the fake research cites, as an operator imports them for a local run. */
    private static String documents() {
        Path out = temp("ai-studio-lw-docs-");
        var json = JsonMapper.builder().build();
        for (var topic : PlanningFixtures.bundled().topics()) {
            for (var doc : topic.documents()) {
                Map<String, Object> file = new LinkedHashMap<>();
                file.put("url", FakeWorkerAuthor.url(topic.key(), doc));
                file.put("title", doc.title());
                file.put("publisher", doc.publisher());
                file.put("text", doc.text() + FakeWorkerAuthor.SUFFIX);
                file.put("verifiedBy", "local-e2e");
                file.put("verifiedAt", "2026-11-30T00:00:00Z");
                try {
                    Files.writeString(out.resolve(topic.key() + "-" + doc.id() + ".json"), json.writeValueAsString(file));
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
        }
        return out.toString();
    }

    private static byte[] standIn(ProductionSpec.View view) throws IOException {
        var image = new java.awt.image.BufferedImage(328, 690, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setColor(new java.awt.Color(0xE02020 + view.ordinal() * 0x2030));
        g.fillRect(0, 0, 328, 690);
        g.setColor(java.awt.Color.BLACK); // texture the motion probe can follow, as in the V2-05B E2E
        for (int y = 0; y < 690; y += 120) {
            g.fillRect(0, y, 328, 40);
        }
        g.dispose();
        var out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static String sha256(byte[] content) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fakes {
        /** The same fixed command shape as the protected runner, without its operating-system protection. */
        @Bean
        @Primary
        MediaProcessRunner directRunner() throws IOException {
            Path scratch = Files.createTempDirectory("ai-studio-lw-scratch-").toRealPath();
            return new MediaProcessRunner() {
                @Override
                public boolean ready() {
                    return true;
                }

                @Override
                public Path prepare(Scratch owner) throws IOException {
                    return Files.createDirectories(scratch.resolve("r" + owner.requestId() + "-i" + owner.itemId() + "-a"
                            + owner.attempt()));
                }

                @Override
                public Result run(Command command, BooleanSupplier cancelled) throws IOException, InterruptedException {
                    if (FFMPEG == null) {
                        throw new IOException("FFmpeg is not configured for this test run");
                    }
                    boolean ffmpeg = command.tool() == Tool.FFMPEG;
                    String suffix = System.getProperty("os.name").startsWith("Windows") ? ".exe" : "";
                    List<String> args = new ArrayList<>(List.of(Path.of(FFMPEG).resolve((ffmpeg ? "ffmpeg" : "ffprobe")
                            + suffix).toString()));
                    if (ffmpeg) {
                        args.add("-nostdin");
                    }
                    args.addAll(command.arguments());
                    Path directory = prepare(command.scratch());
                    Path out = Files.createTempFile(directory, "out-", ".txt");
                    Path err = Files.createTempFile(directory, "err-", ".txt");
                    Process process = new ProcessBuilder(args).directory(directory.toFile()).redirectOutput(out.toFile())
                            .redirectError(err.toFile()).start();
                    process.getOutputStream().close();
                    if (!process.waitFor(5, TimeUnit.MINUTES)) {
                        process.destroyForcibly();
                        throw new IOException("timeout");
                    }
                    String tail = Files.readString(err, StandardCharsets.UTF_8);
                    return new Result(process.exitValue(), Files.readString(out, StandardCharsets.UTF_8),
                            tail.substring(Math.max(0, tail.length() - 65536)));
                }
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired AdminAccountService accounts;
    @Autowired ChannelService channels;
    @Autowired BudgetPolicyService policies;
    @Autowired BudgetControlService control;
    @Autowired ProductionExecutor executor;
    @Autowired LocalWorkerHub hub;
    @Autowired JsonMapper json;
    @Autowired org.springframework.context.ApplicationContext application;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.aistudio.production.media.product.AttemptRender attemptRender;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean VisionTasks vision;
    private static final String MOCK_FINAL_MODEL = "mock-final-vision";
    private final JdbcTemplate jdbc = new JdbcTemplate(DB.dataSource());
    private AdminPrincipal admin;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theProductionStartCarriesAFakeRequestToAPlayableFileWithoutAnyManualWorkerStep(boolean legacyEdit)
            throws Exception {
        produce(legacyEdit, false);
    }

    @org.junit.jupiter.api.Test
    void pantomimeToMybox() throws Exception {
        produce(false, true);
    }

    private void produce(boolean legacyEdit, boolean animation) throws Exception {
        long draftsBefore = draftCount();
        long id = request(animation);
        assertThat(jdbc.queryForObject("SELECT CONCAT(mode, ':', state) FROM request_automation_grant WHERE "
                + "production_request_id = ?", String.class, id)).isEqualTo("FAKE:ACTIVE");

        // DISCOVER, SELECT, RESEARCH, SCRIPT (Codex verdict PASS) and SCENES are carried by the local Worker alone.
        await(() -> "SUCCEEDED".equals(stepStatus(id, "SCENES")) && hub.open() == 0,
                Duration.ofMinutes(4), () -> describe(id));
        assertThat(jdbc.queryForList("SELECT DISTINCT CONCAT(role, ':', state, ':', exit_class) FROM worker_run WHERE "
                + "production_request_id = ?", String.class, id)).containsExactlyInAnyOrder("CLAUDE:ADOPTED:OK",
                        "CODEX:ADOPTED:OK");
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT job_id) FROM worker_run WHERE production_request_id = ? "
                + "AND exchange_kind = 'STAGE'",
                Integer.class, id)).isEqualTo(4); // DISCOVER, RESEARCH, SCRIPT, SCENES
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_script_approval WHERE production_request_id = ?",
                Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation WHERE production_request_id = ?",
                Integer.class, id)).isZero(); // nothing paid before the approved specification
        assertThat(draftCount() - draftsBefore).isEqualTo(4);
        assertThat(hub.open()).isZero();

        assumeTrue(FFMPEG != null, "real FFmpeg media environment not configured");
        // RENDER waits for Claude's edit plan from the local Worker, then renders it
        if (!legacyEdit) {
            mockOperationalFinalVision(id);
        }
        Instant end = Instant.now().plus(Duration.ofMinutes(4));
        String instance = jdbc.queryForObject("SELECT DISTINCT worker_instance FROM worker_run WHERE "
                + "production_request_id = ?", String.class, id);
        String editToken;
        Map<String, Object> frozen;
        List<Map<String, Object>> ledger;
        synchronized (hub) {
            while (!"RETRY_WAIT".equals(stepStatus(id, "RENDER")) && "RUNNING".equals(requestStatus(id))
                    && Instant.now().isBefore(end)) {
                if (!executor.runOnce("local-worker-e2e-media")) {
                    Thread.sleep(300);
                }
            }
            assertThat(stepStatus(id, "RENDER")).as(describe(id)).isEqualTo("RETRY_WAIT");
            assertThat(json.readTree(frozenEdit(id).get("input_json").toString()).path("guidanceVersion").asString())
                    .isEqualTo("edit-director-guidance-2");
            if (legacyEdit) {
                storeLegacyEditFixture(id);
            }
            frozen = frozenEdit(id);
            ledger = effectLedger(id);
            // Simulate a backend that stopped after issuing the edit and left an expired media lease.
            jdbc.update("UPDATE production_request SET lease_owner = 'stale-render', "
                    + "lease_until = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE id = ?", id);
            // Discard the first offer as if its loopback response was lost. The real Worker
            // must receive the same token when it polls and execute exactly once.
            var firstOffer = hub.claim(instance);
            assertThat(firstOffer).containsEntry("kind", "EDIT");
            editToken = (String) firstOffer.get("token");
            assertThat(hub.claim(instance)).isEqualTo(firstOffer);
        }
        while ("RUNNING".equals(requestStatus(id)) && Instant.now().isBefore(end)) {
            if (!executor.runOnce("local-worker-e2e-media")) {
                Thread.sleep(300);
            }
        }
        assertThat(requestStatus(id)).as(describe(id)).isEqualTo("SUCCEEDED");
        assertThat(stepStatus(id, "QC")).isEqualTo("SUCCEEDED");
        assertThat(frozenEdit(id)).isEqualTo(frozen);
        assertThat(effectLedger(id)).isEqualTo(ledger);
        JsonNode media = body(PATH + "/" + id + "/media");
        JsonNode mp4 = null;
        for (JsonNode asset : media.path("assets")) {
            if ("MP4".equals(asset.path("role").asString())) {
                mp4 = asset;
            }
        }
        assertThat(mp4).as(media.toString()).isNotNull();
        byte[] content = mvc.perform(get(PATH + "/" + id + "/media/" + mp4.path("id").asString())
                .with(ApiTestSupport.as(admin))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(sha256(content)).isEqualTo(jdbc.queryForObject("SELECT a.sha256 FROM production_media_asset a JOIN "
                + "production_media_item i ON i.id = a.item_id WHERE i.production_request_id = ? AND a.role = 'MP4' "
                + "AND a.state = 'FINAL'", String.class, id));
        String out = System.getenv("AI_STUDIO_TEST_MEDIA_OUT");
        if (out != null) {
            Files.createDirectories(Path.of(out));
            Files.write(Path.of(out).resolve("v2-05c-local-worker.mp4"), content);
        }
        assertThat(hub.submitted("another-instance", editToken)).isEqualTo("UNKNOWN");
        assertThat(hub.submitted(instance, editToken)).isEqualTo("ADOPTED");
        if (animation) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_step WHERE production_request_id = ? "
                    + "AND stage = 'TTS'", Integer.class, id)).isZero();
            assertThat(media.path("assets").toString()).doesNotContain("PCM_AUDIO");
            var edit = json.readTree(frozen.get("input_json").toString());
            assertThat(edit.path("pcmSha256").asString()).isEmpty();
            var preset = json.readTree(Files.readString(Path.of("../docs/v2/channel-presets/ifnova-2d-prompts.json")));
            var scene = edit.path("scenes").path(0);
            assertThat(scene.path("editDirection")).isEqualTo(preset.path("channel").path("edit"));
            assertThat(scene.path("audioDirection")).isEqualTo(preset.path("channel").path("audio"));
            assertThat(scene.path("actions").path(0).path("event").path("frames").asInt()).isPositive();
        } else {
            verifyEdit(id, content);
        }
        verifyQualityExchange(id, media, content, legacyEdit);
        if (!legacyEdit) {
            com.aistudio.production.api.MockMyboxDelivery.verify(jdbc, application, json, storage, id, content);
        }
        BigDecimal cost = new BigDecimal(body(PATH + "/" + id).path("recognizedKrw").asString());
        assertThat(cost).isLessThanOrEqualTo(new BigDecimal("3000"));
        assertThat(cost).isEqualByComparingTo(jdbc.queryForObject("SELECT SUM(r.recognized_cost_krw) FROM "
                + "provider_operation o JOIN budget_reservation r ON r.id = o.reservation_id WHERE "
                + "o.production_request_id = ?", BigDecimal.class, id));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation o JOIN budget_reservation r ON "
                + "r.id = o.reservation_id WHERE o.production_request_id = ? AND (o.status <> 'SETTLED' OR "
                + "o.applied_at IS NULL OR r.reserved_remaining_krw <> 0)", Integer.class, id)).isZero();
        await(() -> "COMPLETED".equals(jdbc.queryForObject("SELECT state FROM request_automation_grant WHERE "
                + "production_request_id = ?", String.class, id)), Duration.ofSeconds(20), () -> describe(id));
    }

    private void mockOperationalFinalVision(long requestId) throws Exception {
        org.mockito.Mockito.doReturn(true).when(vision).ready(requestId);
        org.mockito.Mockito.doAnswer(call -> {
            com.aistudio.production.contract.MediaStageWork.Context context = call.getArgument(0);
            assertThat(context.owner().requestId()).isEqualTo(requestId);
            assertThat(context.stage()).isEqualTo(ProductionStage.QC);
            String hash = call.getArgument(2);
            List<String> checks = call.getArgument(3);
            List<VisionTasks.Image> samples = call.getArgument(6);
            assertThat(samples).hasSize(6).allMatch(sample -> sample.bytes().length > 0);
            var input = new VisionTasks.Input(VisionTasks.SCHEMA, MOCK_FINAL_MODEL, "QC", "FINAL", hash, checks,
                    call.getArgument(4), call.getArgument(5), java.util.stream.IntStream.range(0, samples.size())
                            .mapToObj(i -> new VisionTasks.Attachment("image-%02d.jpg".formatted(i),
                                    sha256(samples.get(i).bytes()), samples.get(i).atMs())).toList());
            String inputHash = com.aistudio.production.contract.PlanningJson.encode(input).hash();
            var verdict = new VisionTasks.Result(VisionTasks.SCHEMA, inputHash, "PASS",
                    checks.stream().collect(java.util.stream.Collectors.toMap(check -> check, check -> "PASS")),
                    "Mock response to the sampled final video");
            assertThat(VisionTasks.valid(input, inputHash, verdict)).isTrue();
            return new VisionTasks.Review(input, verdict);
        }).when(vision).request(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("FINAL"),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyMap(),
                org.mockito.ArgumentMatchers.anyList());
        com.aistudio.production.media.product.MockFinalVision.useOperational(attemptRender, requestId);
    }

    private void verifyQualityExchange(long id, JsonNode media, byte[] mp4, boolean legacyEdit) throws Exception {
        var edit = json.readTree(frozenEdit(id).get("input_json").toString());
        var quality = edit.path("quality");
        assertThat(quality.size()).isEqualTo(edit.path("shots").size() * 2);
        for (int i = 0; i < quality.size(); i += 2) {
            var image = quality.get(i).path("evidence");
            var video = quality.get(i + 1).path("evidence");
            assertThat(image.path("model").asString()).isEqualTo("local-fixture-vision-1");
            assertThat(image.path("input").path("kind").asString()).isEqualTo("IMAGE");
            assertThat(video.path("input").path("predecessorSha256").asString())
                    .isEqualTo(image.path("input").path("mediaSha256").asString());
            assertThat(video.path("input").path("mediaSha256").asString())
                    .isEqualTo(edit.path("clipSha256").path(edit.path("shots").get(i / 2).path("id").asString()).asString());
        }
        var assets = new ArrayList<JsonNode>();
        media.path("assets").forEach(assets::add);
        String manifestId = assets.stream().filter(a -> "MANIFEST".equals(a.path("role").asString()))
                .findFirst().orElseThrow().path("id").asString();
        var manifest = body(PATH + "/" + id + "/media/" + manifestId);
        assertThat(manifest.path("quality")).isEqualTo(quality);
        var appliedEdit = manifest.path("edit");
        assertThat(appliedEdit.path("codexReview").path("verdict").asString()).isEqualTo("PASS");
        assertThat(appliedEdit.path("codexReview").path("planSha256")).isEqualTo(appliedEdit.path("planSha256"));
        assertThat(manifest.path("finalVision").path("input").path("mediaSha256").asString()).isEqualTo(sha256(mp4));
        if (legacyEdit) {
            assertThat(manifest.path("finalVision").path("semanticChecksPending").isArray()).isTrue();
            assertThat(manifest.path("technicalQcSha256").asString()).matches("[0-9a-f]{64}");
        } else {
            assertThat(manifest.path("finalVision").path("input").path("model").asString()).isEqualTo(MOCK_FINAL_MODEL);
            assertThat(manifest.path("finalVision").path("result").path("verdict").asString()).isEqualTo("PASS");
        }
    }

    private long draftCount() throws IOException {
        Path drafts = exchange().resolve("draftScript");
        if (!Files.isDirectory(drafts)) {
            return 0;
        }
        try (var files = Files.list(drafts)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".json")).count();
        }
    }

    private Map<String, Object> frozenEdit(long id) {
        return jdbc.queryForMap("SELECT id, edit_revision, input_json, input_sha256 FROM production_edit_task "
                + "WHERE production_request_id = ?", id);
    }

    private List<Map<String, Object>> effectLedger(long id) {
        return jdbc.queryForList("SELECT o.id, o.status, r.recognized_cost_krw, r.reserved_remaining_krw "
                + "FROM provider_operation o JOIN budget_reservation r ON r.id = o.reservation_id "
                + "WHERE o.production_request_id = ? ORDER BY o.id", id);
    }

    /** Materialize the row an older backend would have issued, before the new Worker resumes it. */
    private void storeLegacyEditFixture(long id) throws IOException {
        byte[] source;
        try (var resource = getClass().getResourceAsStream("/edit/edit-director-guidance-1.md")) {
            source = java.util.Objects.requireNonNull(resource).readAllBytes();
        }
        var input = (tools.jackson.databind.node.ObjectNode) json.readTree(frozenEdit(id).get("input_json").toString());
        input.put("guidanceVersion", "edit-director-guidance-1");
        input.put("guidance", new String(source, StandardCharsets.UTF_8));
        input.put("guidanceSha256", sha256(source));
        var frozen = PlanningJson.encode(input);
        assertThat(jdbc.update("UPDATE production_edit_task SET input_json = ?, input_sha256 = ? "
                + "WHERE production_request_id = ? AND state = 'ISSUED'", frozen.json(), frozen.hash(), id)).isEqualTo(1);
    }

    /**
     * The applied edit plan is what the MP4 holds: the measured actions got their material's sound at the measured
     * hit, shots without an action got none, and the picture of a shot starts where the plan's used part starts.
     */
    private void verifyEdit(long id, byte[] mp4) throws Exception {
        assertThat(jdbc.queryForList("SELECT state FROM production_edit_task WHERE production_request_id = ?",
                String.class, id)).containsExactly("APPLIED");
        assertThat(jdbc.queryForList("SELECT CONCAT(role, ':', state, ':', exit_class) FROM worker_run WHERE "
                + "production_request_id = ? AND exchange_kind = 'EDIT'", String.class, id))
                .containsExactlyInAnyOrder("CLAUDE:ADOPTED:OK", "CODEX:ADOPTED:OK");
        // Codex reviewed exactly the plan bytes the server applied (IMPL8); it did not write a plan of its own
        try (var reviews = Files.list(exchange().resolve("editReview"))) {
            String task = frozenEdit(id).get("id").toString();
            Path review = reviews.filter(p -> p.getFileName().toString().startsWith(task + "-"))
                    .findFirst().orElseThrow();
            JsonNode envelope = json.readTree(Files.readString(review));
            assertThat(envelope.path("schema").asString()).isEqualTo("edit-review-1");
            assertThat(envelope.path("review").path("verdict").asString()).isEqualTo("PASS");
            assertThat(envelope.path("planSha256").asString()).isEqualTo(sha256(Files.readAllBytes(
                    exchange().resolve("editResult").resolve(review.getFileName()))));
        }
        assertThat(jdbc.queryForObject("SELECT attempts FROM production_step WHERE production_request_id = ? AND "
                + "stage = 'RENDER'", Integer.class, id)).isEqualTo(1); // waiting for the edit cost no attempt
        JsonNode edit = json.readTree(jdbc.queryForObject("SELECT a.lineage_json FROM production_media_asset a JOIN "
                + "production_media_item i ON i.id = a.item_id WHERE i.production_request_id = ? AND a.role = 'MP4' "
                + "AND a.state = 'FINAL'", String.class, id)).path("edit");
        var frozen = frozenEdit(id);
        var input = json.readTree(frozen.get("input_json").toString());
        assertThat(edit.path("inputSha256").asString()).isEqualTo(frozen.get("input_sha256"));
        assertThat(edit.path("guidance").asString()).isEqualTo(input.path("guidanceVersion").asString()
                + ":" + input.path("guidanceSha256").asString());
        assertThat(edit.path("planSha256").asString()).isEqualTo(jdbc.queryForObject("SELECT plan_sha256 FROM "
                + "production_edit_task WHERE production_request_id = ?", String.class, id));
        List<String> refined = new ArrayList<>();
        edit.path("events").forEach(e -> {
            if ("REFINED".equals(e.path("status").asString())) {
                refined.add(e.path("material").asString() + "@" + e.path("shotId").asString());
            }
        });
        assertThat(refined).as(edit.path("events").toString()).hasSize(2)
                .anyMatch(e -> e.startsWith("METAL@")).anyMatch(e -> e.startsWith("PAPER@"));
        Map<String, JsonNode> placements = new LinkedHashMap<>();
        edit.path("placements").forEach(pl -> placements.put(pl.path("soundId").asString(), pl));
        assertThat(placements.keySet()).as(edit.toString()).containsExactlyInAnyOrder("metal-clank", "paper-flop",
                "calm-bed");
        short[] audio = audio(mp4);
        for (var sound : List.of(SOUNDS.get(0), SOUNDS.get(1))) {
            JsonNode placed = placements.get(sound.id());
            int hit = (int) (placed.path("startSample").asLong() + IMPACT - placed.path("offsetSamples").asLong());
            double at = tone(audio, hit, 2_400, sound.hz());
            double before = tone(audio, hit - 9_600, 2_400, sound.hz());
            System.out.println("placed " + sound.id() + " event " + placed.path("eventId").asString() + " start "
                    + placed.path("startSample").asLong() + " hit sample " + hit + " (" + hit / 48 + " ms) energy "
                    + at + " before " + before);
            assertThat(at).as(sound.id() + " at its hit").isGreaterThan(20 * Math.max(before, 1e-3));
        }
        // shots without a measured action carry no Foley: no metal or paper tone anywhere outside the two hits
        Map<String, JsonNode> uses = new LinkedHashMap<>();
        edit.path("shots").forEach(shot -> uses.put(shot.path("shotId").asString(), shot));
        double loudest = Math.min(tone(audio, hitOf(placements.get("metal-clank")), 2_400, 5000),
                tone(audio, hitOf(placements.get("paper-flop")), 2_400, 7500));
        boolean compared = false;
        for (JsonNode shot : input.path("shots")) {
            String shotId = shot.path("id").asString();
            boolean action = refined.stream().anyMatch(e -> e.endsWith("@" + shotId));
            int from = shot.path("startFrame").asInt() * 1_600;
            int to = shot.path("endFrame").asInt() * 1_600;
            if (!action) {
                for (int at = from; at + 2_400 <= to; at += 2_400) {
                    assertThat(tone(audio, at, 2_400, 5000)).as("metal in " + shotId).isLessThan(loudest / 20);
                    assertThat(tone(audio, at, 2_400, 7500)).as("paper in " + shotId).isLessThan(loudest / 20);
                }
            }
            int use = uses.get(shotId).path("useStartFrame").asInt();
            if (!compared && !action && use >= 6 && shot.path("transitionIn").asInt() == 0
                    && shot.path("transitionOut").asInt() == 0) {
                int t = shot.path("startFrame").asInt() + 5;
                byte[] shown = frame(mp4, t);
                byte[] planned = frame(clip(id, shotId), use + 5);
                byte[] unedited = frame(clip(id, shotId), 5);
                double toPlanned = difference(shown, planned);
                double toUnedited = difference(shown, unedited);
                System.out.println("shot " + shotId + " uses clip from " + use + ": frame difference to planned "
                        + toPlanned + ", to unedited " + toUnedited);
                assertThat(toPlanned).isLessThan(toUnedited).isLessThan(8);
                compared = true;
            }
        }
        assertThat(compared).as("a shot without action whose used part starts later").isTrue();
    }

    private static int hitOf(JsonNode placed) {
        return (int) (placed.path("startSample").asLong() + IMPACT - placed.path("offsetSamples").asLong());
    }

    /** Goertzel power of one frequency over a window, per sample. */
    private static double tone(short[] pcm, int from, int length, double hz) {
        double w = 2 * Math.PI * hz / 48_000;
        double c = 2 * Math.cos(w);
        double s1 = 0;
        double s2 = 0;
        for (int i = Math.max(0, from); i < Math.min(pcm.length, from + length); i++) {
            double s0 = pcm[i] / 32768.0 + c * s1 - s2;
            s2 = s1;
            s1 = s0;
        }
        return (s1 * s1 + s2 * s2 - c * s1 * s2) / length;
    }

    private Path clip(long id, String shot) {
        String relative = jdbc.queryForObject("SELECT a.relative_path FROM production_media_asset a JOIN "
                + "production_media_item i ON i.id = a.item_id WHERE i.production_request_id = ? AND "
                + "a.role = 'NORMALIZED_VIDEO' AND a.state = 'FINAL' AND i.target_key LIKE ?", String.class, id,
                "video:" + shot + "@%");
        return Path.of(context().getEnvironment().getProperty("ai-studio.production.media.storage-root"))
                .resolve(relative);
    }

    @Autowired org.springframework.context.ApplicationContext appContext;

    private org.springframework.context.ApplicationContext context() {
        return appContext;
    }

    private static short[] audio(byte[] mp4) throws Exception {
        Path file = Files.createTempFile("lw-final-", ".mp4");
        Files.write(file, mp4);
        byte[] raw = ffmpeg(List.of("-v", "error", "-i", file.toString(), "-vn", "-ac", "1", "-ar", "48000", "-f",
                "s16le", "pipe:1"));
        short[] out = new short[raw.length / 2];
        java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out);
        return out;
    }

    private static byte[] frame(byte[] mp4, int index) throws Exception {
        Path file = Files.createTempFile("lw-frame-", ".mp4");
        Files.write(file, mp4);
        return frame(file, index);
    }

    private static byte[] frame(Path video, int index) throws Exception {
        return ffmpeg(List.of("-v", "error", "-i", video.toString(), "-an", "-vf", "select=eq(n\\," + index
                + "),scale=96:160:flags=area,format=gray", "-frames:v", "1", "-f", "rawvideo", "pipe:1"));
    }

    private static double difference(byte[] a, byte[] b) {
        assertThat(a).hasSize(96 * 160);
        assertThat(b).hasSize(96 * 160);
        long sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += Math.abs((a[i] & 255) - (b[i] & 255));
        }
        return (double) sum / a.length;
    }

    private static byte[] ffmpeg(List<String> arguments) throws Exception {
        String suffix = System.getProperty("os.name").startsWith("Windows") ? ".exe" : "";
        List<String> command = new ArrayList<>(List.of(Path.of(FFMPEG).resolve("ffmpeg" + suffix).toString()));
        command.addAll(arguments);
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        byte[] out = process.getInputStream().readAllBytes();
        assertThat(process.waitFor()).isZero();
        return out;
    }

    private long request(boolean animation) throws Exception {
        admin = ApiTestSupport.admin(accounts, jdbc);
        Actor actor = Actor.admin(admin.id());
        if (!control.get().spendingEnabled()) {
            policies.create("SYSTEM", null, null, "DAY", new BigDecimal("100000"), "UTC", null, actor);
            policies.create("SYSTEM", null, null, "MONTH", new BigDecimal("100000"), "UTC", null, actor);
            control.setSpending(true, "local worker e2e", control.get().version(), actor);
        }
        Map<String, Object> options = null;
        if (animation) {
            var preset = json.readTree(Files.readString(Path.of("../docs/v2/channel-presets/ifnova-2d-prompts.json")));
            options = Map.of("animation", Map.of("mode", "PANTOMIME", "contentType", "SHORTS", "fps", 30,
                    "width", 1280, "height", 720, "alternatives", List.of(),
                    "imageModel", com.aistudio.production.media.provider.ProviderInputs.KLEIN_TEXT,
                    "videoModel", com.aistudio.production.media.provider.ProviderInputs.LONGCAT,
                    "channel", preset.path("channel"),
                    "character", Map.of("id", "STANDIN", "name", "NOVA 2D", "version", "1.0",
                            "prompt", preset.path("character").path("prompt").asString())));
        }
        long channel = channels.create(ApiTestSupport.uniqueKey("local-worker"), "en", "UTC", new ChannelSettings("SHORTS",
                40, 60, 480, 720, DiscoveryFixtures.STRATEGY, DiscoveryFixtures.AUDIENCE, "Energetic and clear",
                "Clean infographic", true, options), actor).channel().id();
        policies.create("CONTENT_TYPE", channel, "SHORTS", "LIFETIME", new BigDecimal("3000"), "UTC", null, actor);
        policies.create("CHANNEL", channel, null, "DAY", new BigDecimal("50000"), "UTC", null, actor);
        String key = ApiTestSupport.uniqueKey("local-worker");
        mvc.perform(post(PATH).with(ApiTestSupport.as(admin)).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"channelId\":\"" + channel
                                + "\",\"contentType\":\"SHORTS\",\"candidateCount\":5,\"selectionMode\":\"AUTO\","
                                + "\"pipelineVersion\":\"v2-media-3\"}")).andExpect(status().isCreated());
        return jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = ?", Long.class, key);
    }

    private static void await(BooleanSupplier done, Duration limit, Supplier<String> describe)
            throws InterruptedException {
        Instant end = Instant.now().plus(limit);
        while (!done.getAsBoolean()) {
            assertThat(Instant.now()).as(describe.get()).isBefore(end);
            Thread.sleep(250);
        }
    }

    private JsonNode body(String path) throws Exception {
        return json.readTree(mvc.perform(get(path).with(ApiTestSupport.as(admin))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private String requestStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM production_request WHERE id = ?", String.class, id);
    }

    private String stepStatus(long id, String stage) {
        return jdbc.queryForObject("SELECT status FROM production_step WHERE production_request_id = ? AND stage = ?",
                String.class, id, stage);
    }

    private String describe(long id) {
        return jdbc.queryForList("SELECT stage, status, attempts, last_error_code FROM production_step WHERE "
                + "production_request_id = ? ORDER BY id", id) + " grant=" + jdbc.queryForList(
                        "SELECT state, reason FROM request_automation_grant WHERE production_request_id = ?", id)
                + " runs=" + jdbc.queryForList("SELECT job_id, role, state, exit_class FROM worker_run WHERE "
                        + "production_request_id = ? ORDER BY id", id);
    }
}
