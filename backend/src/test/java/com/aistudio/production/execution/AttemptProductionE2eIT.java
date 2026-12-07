package com.aistudio.production.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.doReturn;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import com.aistudio.ApiTestSupport;
import com.aistudio.TestDatabases;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.budget.BudgetControlService;
import com.aistudio.budget.BudgetPolicyService;
import com.aistudio.channel.ChannelService;
import com.aistudio.channel.ChannelSettings;
import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.DiscoveryExecutionPort;
import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.MediaProcessRunner;
import com.aistudio.production.contract.PlanningExecutionPort;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.PlanningProvider;
import com.aistudio.production.contract.ProductionDiscovery;
import com.aistudio.production.contract.ProductionDiscovery.Candidate;
import com.aistudio.production.contract.ProductionDiscovery.Response;
import com.aistudio.production.contract.ProductionDiscovery.Scores;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionPlanning.Research;
import com.aistudio.production.contract.ProductionPlanning.Scene;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionPlanning.Segment;
import com.aistudio.production.contract.ProductionPlanning.Source;
import com.aistudio.production.contract.ProductionPlanning.SourceOrigin;
import com.aistudio.production.contract.ProductionPlanning.SourceStatus;
import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.WorkerExchange;
import com.aistudio.production.discovery.DiscoveryFixtures;
import com.aistudio.production.discovery.DiscoveryRules;
import com.aistudio.production.script.ScriptVerdict;
import com.aistudio.production.stage.TrustedDocuments;
import com.aistudio.production.worker.UserWorkerFlow;
import com.aistudio.production.worker.UserWorkerFlow.Status;
import com.aistudio.production.worker.WorkerEnvelopes;
import com.aistudio.production.worker.WorkerInstructions;
import com.aistudio.production.worker.WorkerPorts.Kind;
import com.aistudio.security.AdminAccountService;
import com.aistudio.security.AdminPrincipal;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * V2-05B: one v2-media-3 request from its creation through the user-run Worker exchange, script approval, production
 * specification, fake suppliers, render and QC to a file that can be played, with the production database account. The
 * media part needs AI_STUDIO_TEST_FFMPEG_DIR; AI_STUDIO_TEST_MEDIA_OUT keeps the MP4.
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
        "ai-studio.production.media.daily-request-limit=9" })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(AttemptProductionE2eIT.Fakes.class)
class AttemptProductionE2eIT {
    private static final String PATH = "/api/v1/production-requests";
    private static final String VENUS = "Why is a day on Venus longer than its year?";
    private static final List<ProductionSpec.View> VIEWS = List.of(ProductionSpec.View.FRONT,
            ProductionSpec.View.FRONT_THREE_QUARTER, ProductionSpec.View.SIDE, ProductionSpec.View.BACK);
    private static final String FFMPEG = System.getenv("AI_STUDIO_TEST_FFMPEG_DIR");
    private static final TestDatabases.TestDatabase DB = TestDatabases.create();
    private static final String APP_USER = "it_attempt_e2e_" + ProcessHandle.current().pid();
    private static final String APP_PASSWORD = java.util.UUID.randomUUID().toString();

    static {
        DB.provisionProductionAccount(APP_USER, APP_PASSWORD);
    }

    private static Path driveRoot;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws IOException {
        DB.register(registry);
        registry.add("spring.datasource.username", () -> APP_USER);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.user", () -> DB.server().user());
        registry.add("spring.flyway.password", () -> DB.server().password());
        String root = Files.createTempDirectory("ai-studio-e2e-media-").toRealPath().toString();
        registry.add("ai-studio.production.media.storage-root", () -> root);
        driveRoot = Files.createTempDirectory("ai-studio-e2e-drive-").toRealPath();
        Path staging = Files.createTempDirectory("ai-studio-e2e-drive-stage-").toRealPath();
        registry.add("ai-studio.production.drive.root", driveRoot::toString);
        registry.add("ai-studio.production.drive.staging-root", staging::toString);
        Path characters = Files.createTempDirectory("ai-studio-e2e-characters-").toRealPath();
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

    /** Not a real character: one flat colour per view with a dark grid, so the drawn picture can be recognised. */
    private static byte[] standIn(ProductionSpec.View view) throws IOException {
        var image = new java.awt.image.BufferedImage(328, 690, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setColor(new java.awt.Color(colour(view)));
        g.fillRect(0, 0, 328, 690);
        g.setColor(java.awt.Color.BLACK);
        for (int y = 0; y < 690; y += 120) {
            g.fillRect(0, y, 328, 40);
        }
        g.dispose();
        var out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static int colour(ProductionSpec.View view) {
        return 0xE02020 + view.ordinal() * 0x2030;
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
        @Bean
        @Primary
        ScriptedDiscoveryProvider scriptedDiscovery() {
            return new ScriptedDiscoveryProvider();
        }

        /** The same fixed command shape as the protected runner, without its operating-system protection. */
        static final java.util.Set<Long> LATE_MOTION = java.util.concurrent.ConcurrentHashMap.newKeySet();

        /** A clip of these requests stands still until its last moments, which no shot shows. */
        private static String late(MediaProcessRunner.Command command, String argument) {
            if (!argument.contains("overlay=x=") || !LATE_MOTION.contains(command.scratch().requestId())) {
                return argument;
            }
            int seconds = Integer.parseInt(command.arguments().get(command.arguments().indexOf("-frames:v") + 1)) / 30;
            return argument.replace("t*2", "max(t-" + (seconds - 1) + ".55\\,0)*2");
        }

        @Bean
        @Primary
        MediaProcessRunner directRunner() throws IOException {
            Path scratch = Files.createTempDirectory("ai-studio-e2e-scratch-").toRealPath();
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
                    command.arguments().forEach(argument -> args.add(late(command, argument)));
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
                    if (process.exitValue() != 0) {
                        System.err.println(args + "\n" + tail.substring(Math.max(0, tail.length() - 1500)));
                    }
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
    @Autowired ManualWorkerExchange exchanges;
    @Autowired WorkerStageAdoption adoption;
    @Autowired DiscoveryExecutionPort discoveryPort;
    @Autowired PlanningExecutionPort planningPort;
    @Autowired PlanningProvider author;
    @Autowired ScriptedDiscoveryProvider discovery;

    @Autowired JsonMapper json;
    @MockitoSpyBean TrustedDocuments documents;
    private final JdbcTemplate jdbc = new JdbcTemplate(DB.dataSource());
    private AdminPrincipal admin;
    private ScriptVerdict.Word verdict = ScriptVerdict.Word.PASS;
    private String rewrite = "";
    private String sceneInstructions;

    @Test
    void oneFakeRequestBecomesAPlayableFileWithItsCost(@TempDir Path files) throws Exception {
        long id = request();
        assertThat(worker(id, files)).isEqualTo(Status.ADOPTED);
        assertThat(worker(id, files)).isEqualTo(Status.SELECTED);
        assertThat(worker(id, files)).isEqualTo(Status.ADOPTED); // RESEARCH
        verdict = ScriptVerdict.Word.REVISE;
        assertThat(worker(id, files)).isEqualTo(Status.REVISION_REQUIRED);
        assertThat(executor.runOnce("nothing-paid-before-approval")).isFalse();
        verdict = ScriptVerdict.Word.PASS;
        rewrite = " Rewritten after the review.";
        assertThat(worker(id, files)).isEqualTo(Status.ADOPTED);
        assertThat(jdbc.queryForList("SELECT state FROM production_script_revision WHERE production_request_id = ? "
                + "ORDER BY revision_no", String.class, id)).containsExactly("SUPERSEDED", "APPROVED");
        String approved = jdbc.queryForObject("SELECT body_sha256 FROM production_script_approval WHERE "
                + "production_request_id = ?", String.class, id);
        assertThat(jdbc.queryForObject("SELECT r.body_hash FROM production_stage_result r JOIN production_step s ON "
                + "s.id = r.step_id WHERE r.request_id = ? AND s.stage = 'SCRIPT'", String.class, id)).isEqualTo(approved);
        assertThat(worker(id, files)).isEqualTo(Status.ADOPTED); // SCENES with the specification
        assertThat(worker(id, files)).isIn(Status.LEASE_UNAVAILABLE, Status.NOT_A_WORKER_STAGE);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation WHERE production_request_id = ?",
                Integer.class, id)).isZero();
        assertThat(sceneInstructions).contains("STANDIN / 1.0 / FRONT_THREE_QUARTER");
        JsonNode planning = body(PATH + "/" + id + "/planning");
        assertThat(planning.path("references")).hasSize(VIEWS.size());
        assertThat(planning.path("references").get(0).path("file").asString()).isEqualTo("standin/1.0/front.png");
        assertThat(planning.path("shots").get(0).path("characters").get(0).path("view").asString()).isEqualTo("FRONT");

        assumeTrue(FFMPEG != null, "real FFmpeg media environment not configured");
        for (int i = 0; i < 4 && "RUNNING".equals(requestStatus(id)); i++) {
            executor.runOnce("e2e-media");
        }
        assertThat(requestStatus(id)).as(describe(id)).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForList("SELECT DISTINCT status FROM production_step WHERE production_request_id = ?",
                String.class, id)).containsExactly("SUCCEEDED");

        JsonNode media = body(PATH + "/" + id + "/media");
        JsonNode mp4 = null;
        int drawn = 0;
        for (JsonNode asset : media.path("assets")) {
            assertThat(asset.path("adoption").asString()).isEqualTo("ADOPTED");
            if ("NORMALIZED_IMAGE".equals(asset.path("role").asString())) {
                String shot = asset.path("target").asString().replaceAll("^image:|@.*", "");
                JsonNode character = null;
                for (JsonNode planned : planning.path("shots")) {
                    character = planned.path("id").asString().equals(shot) ? planned.path("characters").get(0) : character;
                }
                var view = ProductionSpec.View.valueOf(character.path("view").asString());
                var picture = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(mvc.perform(get(PATH + "/" + id
                        + "/media/" + asset.path("id").asString()).with(ApiTestSupport.as(admin))).andReturn().getResponse()
                        .getContentAsByteArray()));
                int at = picture.getWidth() * 420 / 1080; // inside the reference, between two of its bars
                int rgb = picture.getRGB(at, picture.getHeight() * 815 / 1920) & 0xFFFFFF;
                for (int shift = 0; shift <= 16; shift += 8) {
                    assertThat(rgb >> shift & 0xFF).as(view + " " + Integer.toHexString(rgb))
                            .isCloseTo(colour(view) >> shift & 0xFF, org.assertj.core.data.Offset.offset(8));
                }
                String lineage = jdbc.queryForObject("SELECT lineage_json FROM production_media_asset WHERE id = ?",
                        String.class, asset.path("id").asString());
                assertThat(json.readTree(lineage).path("references").get(0).path("file").asString())
                        .isEqualTo("standin/1.0/" + view.name().toLowerCase(java.util.Locale.ROOT) + ".png");
                drawn++;
            }
            if ("MP4".equals(asset.path("role").asString())) {
                mp4 = asset;
            }
        }
        assertThat(mp4).as(media.toString()).isNotNull();
        assertThat(drawn).isEqualTo(planning.path("shots").size());
        byte[] content = mvc.perform(get(PATH + "/" + id + "/media/" + mp4.path("id").asString())
                .with(ApiTestSupport.as(admin))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content)))
                .isEqualTo(jdbc.queryForObject("SELECT a.sha256 FROM production_media_asset a JOIN production_media_item i ON "
                        + "i.id = a.item_id WHERE i.production_request_id = ? AND a.role = 'MP4' AND a.state = 'FINAL'",
                        String.class, id));
        JsonNode delivery = media.path("driveDelivery");
        assertThat(delivery.path("state").asString()).isEqualTo("AWAITING_APPROVAL");
        try (var filesBefore = Files.list(driveRoot)) {
            assertThat(filesBefore).isEmpty();
        }
        String approval = json.writeValueAsString(Map.of("revisionId", delivery.path("revisionId").asString(),
                "assetId", mp4.path("id").asString(), "sha256", mp4.path("sha256").asString()));
        String endpoint = PATH + "/" + id + "/media/drive-delivery";
        String confirmation = approval.substring(0, approval.length() - 1) + ",\"confirmCloud\":true}";
        mvc.perform(post(endpoint).with(ApiTestSupport.as(admin)).contentType("application/json")
                .content(confirmation)).andExpect(status().isConflict());
        mvc.perform(post(endpoint).with(ApiTestSupport.as(admin))
                .contentType("application/json").content(approval.replace(mp4.path("sha256").asString(), "0".repeat(64))))
                .andExpect(status().isConflict());
        for (int retry = 0; retry < 2; retry++) {
            var response = mvc.perform(post(endpoint).with(ApiTestSupport.as(admin))
                    .contentType("application/json").content(approval))
                    .andExpect(status().isOk()).andReturn().getResponse();
            JsonNode copied = json.readTree(response.getContentAsByteArray());
            assertThat(copied.path("state").asString()).isEqualTo("COPIED");
            assertThat(copied.path("cloudSync").asString()).isEqualTo("UNVERIFIED");
        }
        var confirmed = mvc.perform(post(endpoint).with(ApiTestSupport.as(admin)).contentType("application/json")
                .content(confirmation)).andExpect(status().isOk())
                .andExpect(ApiTestSupport.matchesContract()).andReturn().getResponse();
        assertThat(json.readTree(confirmed.getContentAsByteArray()).path("cloudSync").asString())
                .isEqualTo("USER_CONFIRMED");
        try (var filesAfter = Files.walk(driveRoot)) {
            var delivered = filesAfter.filter(Files::isRegularFile).toList();
            assertThat(delivered).hasSize(1);
            assertThat(Files.readAllBytes(delivered.getFirst())).isEqualTo(content);
        }
        Path file = files.resolve("final.mp4");
        Files.write(file, content);
        String out = System.getenv("AI_STUDIO_TEST_MEDIA_OUT");
        if (out != null) {
            Files.createDirectories(Path.of(out));
            Files.write(Path.of(out).resolve("v2-media-3-e2e.mp4"), content);
        }
        // decoding the whole file is the proof that it plays; its frames are exactly the planned ones
        int planned = jdbc.queryForObject("SELECT JSON_VALUE(input_json, '$.frames') FROM production_media_item WHERE "
                + "production_request_id = ? AND kind = 'RENDER'", Integer.class, id);
        assertThat(decodedFrames(file)).isEqualTo(planned);

        JsonNode detail = body(PATH + "/" + id);
        BigDecimal cost = new BigDecimal(detail.path("recognizedKrw").asString());
        assertThat(cost).isEqualByComparingTo(jdbc.queryForObject("SELECT SUM(r.recognized_cost_krw) FROM "
                + "provider_operation o JOIN budget_reservation r ON r.id = o.reservation_id WHERE "
                + "o.production_request_id = ?", BigDecimal.class, id));
        assertThat(cost).isBetween(new BigDecimal("500"), new BigDecimal("3000"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation o JOIN budget_reservation r ON "
                + "r.id = o.reservation_id WHERE o.production_request_id = ? AND (o.status <> 'SETTLED' OR "
                + "o.applied_at IS NULL OR r.reserved_remaining_krw <> 0)", Integer.class, id)).isZero();
        int operations = jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation WHERE production_request_id = ?",
                Integer.class, id);
        assertThat(executor.runOnce("nothing-left")).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation WHERE production_request_id = ?",
                Integer.class, id)).isEqualTo(operations);
    }

    /** II-RV-01: every clip moves, but only in a part the edit removes; the required motion waits for a person. */
    @Test
    void motionThatTheEditRemovesIsNotTheRequiredMotion(@TempDir Path files) throws Exception {
        assumeTrue(FFMPEG != null, "real FFmpeg media environment not configured");
        long id = request();
        Fakes.LATE_MOTION.add(id);
        for (int i = 0; i < 5; i++) {
            worker(id, files);
        }
        for (int i = 0; i < 4; i++) {
            executor.runOnce("e2e-late-motion");
        }
        assertThat(jdbc.queryForObject("SELECT last_error_code FROM production_step WHERE production_request_id = ? AND "
                + "stage = 'RENDER'", String.class, id)).as(describe(id)).isEqualTo("MEDIA_SUBJECT_MOTION_REVIEW_REQUIRED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_media_asset a JOIN production_media_item i ON "
                + "i.id = a.item_id WHERE i.production_request_id = ? AND a.role = 'MP4'", Integer.class, id)).isZero();
    }

    @Test
    void aHeldScriptIsAdoptedOnlyAfterAPersonApprovesExactlyIt(@TempDir Path files) throws Exception {
        long id = request();
        worker(id, files);
        worker(id, files);
        worker(id, files);
        verdict = ScriptVerdict.Word.UNCERTAIN;
        assertThat(worker(id, files)).isEqualTo(Status.HELD);
        verdict = ScriptVerdict.Word.PASS;
        assertThat(worker(id, files)).isEqualTo(Status.LEASE_UNAVAILABLE); // held: nothing to exchange
        JsonNode hold = body(PATH + "/" + id + "/hold");
        assertThat(hold.path("code").asString()).isEqualTo(ProductionHolds.SCRIPT);
        assertThat(hold.path("approvable").asBoolean()).isTrue();
        assertThat(hold.path("script").path("segments").size()).isPositive();
        assertThat(hold.path("verdict").path("verdict").asString()).isEqualTo("UNCERTAIN");
        assertThat(body(PATH + "/" + id).path("worker").path("reason").asString()).isEqualTo("WAITING_FOR_REVIEW");
        decide(id, hold.path("code").asString(), "0".repeat(64), admin, 409);
        decide(id, hold.path("code").asString(), hold.path("subjectSha256").asString(), admin, 200);
        mvc.perform(get(PATH + "/" + id + "/hold").with(ApiTestSupport.as(admin))).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT status FROM production_step WHERE production_request_id = ? AND "
                + "stage = 'SCRIPT'", String.class, id)).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_script_approval WHERE production_request_id = ?",
                Integer.class, id)).isEqualTo(1);
        assertThat(worker(id, files)).isEqualTo(Status.ADOPTED); // SCENES reads the approved script
    }

    // ---------------------------------------------------------------- the user and the two assistants
    private Status worker(long id, Path files) throws IOException {
        var exchange = new WorkerExchangeFiles(files);
        var answered = new boolean[1];
        return new UserWorkerFlow(executor, exchange, exchanges, adoption, executor::selectWorker, discoveryPort,
                planningPort, json, Instant::now, pause -> {
                    if (!answered[0]) {
                        answered[0] = true;
                        answer(id, files, exchange);
                    }
                }).run(id, "e2e-user", Duration.ofSeconds(5), Duration.ofMillis(1)).status();
    }

    private void answer(long id, Path files, WorkerExchangeFiles exchange) {
        try {
            Path newest;
            try (var list = Files.list(files.resolve("requestScript"))) {
                newest = list.max(java.util.Comparator.comparingLong(AttemptProductionE2eIT::jobId)).orElseThrow();
            }
            JsonNode issued = json.readTree(Files.readString(newest));
            var identity = json.treeToValue(issued.path("identity"), WorkerExchange.Identity.class);
            assertThat(issued.path("instructionsVersion").asString()).isNotBlank();
            PlanningJson.Encoded draft;
            PlanningJson.Encoded review;
            switch (identity.stage()) {
                case DISCOVER -> review = draft = PlanningJson.encode(discovery.responses.apply(discoveryPort.input(id)));
                case RESEARCH -> review = draft = PlanningJson.encode(research(planningPort.researchInput(id)));
                case SCRIPT -> {
                    assertThat(issued.path("instructions").asString()).contains("script-verdict-1");
                    assertThat(issued.has("revision")).isEqualTo(!rewrite.isEmpty());
                    var input = planningPort.scriptInput(id);
                    Script script = author.writeScript(input);
                    draft = PlanningJson.encode(new Script(script.language(), script.segments(), script.hookSegmentIds(),
                            script.estimatedDurationMs(), script.timingRuleVersion(), script.editorialIntent() + rewrite));
                    boolean pass = verdict == ScriptVerdict.Word.PASS;
                    var scores = new HashMap<>(ScriptVerdict.MAXIMUM);
                    if (!pass) {
                        scores.put("facts", 5);
                    }
                    review = PlanningJson.encode(new ScriptVerdict(verdict, scores.values().stream().mapToInt(i -> i).sum(),
                            scores, List.of(), pass ? List.of() : List.of("Tighten the ending."), ScriptVerdict.REVIEWER,
                            ScriptVerdict.POLICY, draft.hash(), input.researchRef().bodyHash()));
                }
                case SCENES -> {
                    sceneInstructions = issued.path("instructions").asString();
                    review = draft = PlanningJson.encode(scenes(id));
                }
                default -> throw new IllegalStateException();
            }
            exchange.publish(Kind.DRAFT, identity, WorkerEnvelopes.writeDraft(identity, draft.json(), json));
            exchange.publish(Kind.RESULT, identity, WorkerEnvelopes.writeReview(identity, draft.hash(), review.json(), json));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static long jobId(Path file) {
        return Long.parseLong(file.getFileName().toString().split("-")[0]);
    }

    private Research research(ProductionPlanning.ResearchInput input) {
        Research sample = author.research(input);
        var sources = sample.sources().stream().map(source -> {
            var fixture = documents.find(source.documentHash()).orElseThrow();
            String text = fixture.text() + "\nMock server-held document.";
            String hash = CanonicalJson.sha256Hex(text);
            String url = "https://example.org/research/" + source.id();
            doReturn(Optional.of(new TrustedDocuments.Document(hash, url, source.title(), source.publisher(), text, false)))
                    .when(documents).find(hash);
            return new Source(source.id(), SourceOrigin.RETRIEVED, SourceStatus.VERIFIED, url, source.title(),
                    source.publisher(), "2026-11-29T00:00:00Z", hash);
        }).toList();
        return new Research(sample.question(), sample.angle(), sample.investigations(), sample.claims(), sources,
                sample.limitations(), sample.scriptClaimIds());
    }

    /** Every segment is one or two shots, short enough for one clip. */
    private ProductionPlanning.SpecScenes scenes(long id) {
        var input = planningPort.scenesInput(id);
        var plan = author.planScenes(input);
        Map<String, Segment> segments = new HashMap<>();
        input.script().segments().forEach(segment -> segments.put(segment.id(), segment));
        List<Scene> scenes = new ArrayList<>();
        List<DynamicScenePlan.Scene> intents = new ArrayList<>();
        List<ProductionSpec.Scene> specs = new ArrayList<>();
        for (var draft : plan.scenes()) {
            String narration = String.join(" ", draft.segmentIds().stream().map(s -> segments.get(s).narration()).toList());
            scenes.add(new Scene(draft.id(), draft.order(), draft.segmentIds(), draft.estimatedDurationMs(), narration,
                    draft.visualDescription(), draft.imagePrompt(), draft.direction(), draft.transition(), narration));
            intents.add(new DynamicScenePlan.Scene(draft.id(), draft.segmentIds(), draft.estimatedDurationMs(),
                    DynamicScenePlan.Media.IMAGE_TO_VIDEO, List.of(), draft.order() == 1, DynamicScenePlan.Priority.NORMAL,
                    List.of()));
            List<ProductionSpec.Shot> shots = new ArrayList<>();
            for (String segment : draft.segmentIds()) {
                int parts = draft.segmentIds().size() == 1 && segments.get(segment).narration().length() > 120 ? 2 : 1;
                for (int part = 0; part < parts; part++) {
                    shots.add(new ProductionSpec.Shot(draft.id() + "." + segment + (part == 0 ? "" : "b"), List.of(segment),
                            "a drawn view of the subject", "the subject moves", List.of(new ProductionSpec.Character(
                            "STANDIN", "1.0", VIEWS.get((specs.size() + shots.size()) % VIEWS.size()), "stands",
                            "turns")), List.of("logo"),
                            draft.order() == 1 && shots.isEmpty() ? 9 : 0));
                }
            }
            specs.add(new ProductionSpec.Scene(draft.id(), "explain", draft.segmentIds(), shots));
        }
        return new ProductionPlanning.SpecScenes(plan.visualStyle(), scenes, new DynamicScenePlan(1, intents),
                new ProductionSpec(input.scriptRef().bodyHash(), "calm", specs, List.of(), List.of(), null, List.of()));
    }

    // ---------------------------------------------------------------- helpers
    private void decide(long id, String code, String subject, AdminPrincipal by, int expected) throws Exception {
        mvc.perform(post(PATH + "/" + id + "/hold").with(ApiTestSupport.as(by)).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("code", code, "subjectSha256", subject, "approve", true, "reason",
                        "read and accepted")))).andExpect(status().is(expected)).andExpect(ApiTestSupport.matchesContract());
    }

    private long request() throws Exception {
        admin = ApiTestSupport.admin(accounts, jdbc);
        Actor actor = Actor.admin(admin.id());
        if (!control.get().spendingEnabled()) {
            policies.create("SYSTEM", null, null, "DAY", new BigDecimal("100000"), "UTC", null, actor);
            policies.create("SYSTEM", null, null, "MONTH", new BigDecimal("100000"), "UTC", null, actor);
            control.setSpending(true, "attempt e2e", control.get().version(), actor);
        }
        verdict = ScriptVerdict.Word.PASS;
        rewrite = "";
        target();
        long channel = channels.create(ApiTestSupport.uniqueKey("attempt-e2e"), "en", "UTC", new ChannelSettings("SHORTS", 40,
                60, 480, 720, DiscoveryFixtures.STRATEGY, DiscoveryFixtures.AUDIENCE, "Energetic and clear",
                "Clean infographic", true, null), actor).channel().id();
        policies.create("CONTENT_TYPE", channel, "SHORTS", "LIFETIME", new BigDecimal("3000"), "UTC", null, actor);
        policies.create("CHANNEL", channel, null, "DAY", new BigDecimal("50000"), "UTC", null, actor);
        String key = ApiTestSupport.uniqueKey("attempt-e2e");
        mvc.perform(post(PATH).with(ApiTestSupport.as(admin)).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"channelId\":\"" + channel
                                + "\",\"contentType\":\"SHORTS\",\"candidateCount\":5,\"selectionMode\":\"AUTO\","
                                + "\"pipelineVersion\":\"v2-media-3\"}")).andExpect(status().isCreated());
        long id = jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = ?", Long.class, key);
        assertThat(jdbc.queryForObject("SELECT JSON_VALUE(input_json, '$.prompts.outputSchema') FROM production_media_item "
                + "WHERE production_request_id = ? AND kind = 'PROFILE'", String.class, id))
                .isEqualTo(WorkerInstructions.ATTEMPT_OUTPUT_SCHEMA);
        return id;
    }

    private void target() {
        Candidate target = new Candidate(VENUS, VENUS, "Target: " + VENUS,
                "Compare the effect against familiar everyday scales to make it intuitive.",
                List.of("Show a scale diagram", "Draw a comparison chart", "Close with a clear takeaway"),
                List.of(new ProductionDiscovery.EvidencePlan("TEXTBOOK",
                        "Which physical mechanisms explain this result?"),
                        new ProductionDiscovery.EvidencePlan("PEER_REVIEWED_PAPER",
                                "Which measured observations support the explanation?")),
                List.of(), new Scores(25, 20, 20, 15, 15, 5), "Fixture topic.");
        List<Candidate> list = new ArrayList<>(List.of(target));
        for (Candidate filler : DiscoveryFixtures.fillers(10)) {
            String q = filler.centralQuestion().toLowerCase(java.util.Locale.ROOT);
            if (list.size() < 5 && !q.contains("neutron") && !q.contains("venus") && !q.contains("tardigrade")
                    && !q.contains("saturn")) {
                list.add(filler);
            }
        }
        discovery.responses = input -> new Response(DiscoveryRules.RESPONSE_VERSION, list.subList(0, input.candidateCount()));
    }

    private JsonNode body(String path) throws Exception {
        return json.readTree(mvc.perform(get(path).with(ApiTestSupport.as(admin))).andExpect(status().isOk())
                .andExpect(ApiTestSupport.matchesContract()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    }

    private String requestStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM production_request WHERE id = ?", String.class, id);
    }

    private String describe(long id) {
        return jdbc.queryForList("SELECT stage, status, attempts, last_error_code FROM production_step WHERE "
                + "production_request_id = ? ORDER BY id", id).toString();
    }

    private static int decodedFrames(Path file) throws Exception {
        String suffix = System.getProperty("os.name").startsWith("Windows") ? ".exe" : "";
        Process process = new ProcessBuilder(Path.of(FFMPEG).resolve("ffprobe" + suffix).toString(), "-v", "error",
                "-select_streams", "v:0", "-count_frames", "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0",
                file.toString()).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        assertThat(process.waitFor()).as(out).isZero();
        return Integer.parseInt(out.replaceAll("[^0-9].*", ""));
    }
}
