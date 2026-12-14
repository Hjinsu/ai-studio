package com.aistudio.production.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.aistudio.ApiTestSupport;
import com.aistudio.TestDatabases;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.budget.BudgetPolicyService;
import com.aistudio.channel.ChannelService;
import com.aistudio.security.AdminAccountService;

/** U15 and the request contract of {@code v2-media-3} on a real MariaDB. */
@Tag("integration")
@SpringBootTest(properties = "ai-studio.production.media.attempt-pipeline-enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttemptPipelineRequestIT {
    private static final TestDatabases.TestDatabase DB = TestDatabases.create();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        DB.register(registry);
    }

    @Autowired MockMvc mvc;
    @Autowired AdminAccountService accounts;
    @Autowired ChannelService channels;
    @Autowired BudgetPolicyService policies;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.aistudio.production.media.storage.MediaProfileMapper profiles;
    @Autowired tools.jackson.databind.json.JsonMapper json;

    @BeforeAll
    void globalPolicies() {
        Actor actor = Actor.admin(ApiTestSupport.admin(accounts, jdbc).id());
        policies.create("SYSTEM", null, null, "DAY", new BigDecimal("100000"), "UTC", null, actor);
        policies.create("SYSTEM", null, null, "MONTH", new BigDecimal("100000"), "UTC", null, actor);
    }

    @Test
    void oneRequestPerChannelDayWithTheWholeVideoCapAndTheNewStageOrder() throws Exception {
        long channel = channel("Asia/Seoul");
        var actor = Actor.admin(ApiTestSupport.admin(accounts, jdbc).id());
        channels.createConfigRevision(channel, 1, editorialSettings("original channel direction"), null, actor);
        String key = ApiTestSupport.uniqueKey("daily");
        assertThat(create(channel, key, "v2-media-3")).isEqualTo(201);
        assertThat(create(channel, key, "v2-media-3")).isEqualTo(200); // replay is not a second request
        assertThat(create(channel, ApiTestSupport.uniqueKey("daily"), "v2-media-3")).isNotIn(200, 201);
        assertThat(create(channel("Asia/Seoul"), ApiTestSupport.uniqueKey("daily"), "v2-media-3")).isEqualTo(201);
        var row = jdbc.queryForMap("SELECT id, pipeline_version, limit_krw FROM production_request WHERE request_key = ?", key);
        assertThat(row.get("pipeline_version")).isEqualTo("v2-media-3");
        assertThat((BigDecimal) row.get("limit_krw")).isEqualByComparingTo("9000");
        long requestId = ((Number) row.get("id")).longValue();
        var frozen = profiles.find(requestId);
        var profile = json.readValue(frozen.json(), com.aistudio.production.contract.RealMediaProfile.class);
        assertThat(profile.prompts().planningAvailableKrw()).isEqualTo("9000.000000");
        assertThat(profile.prompts().worker().values()).allSatisfy(prompt -> {
            assertThat(prompt.intact()).isTrue();
            assertThat(prompt.text()).contains("original channel direction", "9000.000000");
        });
        assertThat(profile.prompts().worker().get(com.aistudio.production.contract.ProductionStage.SCENES).text())
                .contains("omit repeated locations");
        channels.createConfigRevision(channel, 2, editorialSettings("updated channel direction"), null, actor);
        assertThat(profiles.find(requestId)).isEqualTo(frozen);
        assertThat(jdbc.queryForList("SELECT stage FROM production_step WHERE production_request_id = ? ORDER BY id",
                String.class, row.get("id"))).containsSubsequence("SCRIPT", "SCENES", "TTS", "IMAGE", "SUBTITLE");
    }

    @Test
    void theDayIsTheChannelsCalendarDay() throws Exception {
        long channel = channel("Asia/Seoul");
        String key = ApiTestSupport.uniqueKey("yesterday");
        assertThat(create(channel, key, "v2-media-3")).isEqualTo(201);
        LocalDateTime midnight = Instant.now().atZone(ZoneId.of("Asia/Seoul")).toLocalDate()
                .atStartOfDay(ZoneId.of("Asia/Seoul")).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        jdbc.update("UPDATE production_request SET created_at = ? WHERE request_key = ?", midnight.minusSeconds(1), key);
        assertThat(create(channel, ApiTestSupport.uniqueKey("today"), "v2-media-3")).isEqualTo(201);
        String second = ApiTestSupport.uniqueKey("today");
        jdbc.update("UPDATE production_request SET created_at = ? WHERE request_key = ?", midnight, key);
        assertThat(create(channel, second, "v2-media-3")).isNotIn(200, 201);
    }

    @Test
    void simultaneousCreationsFindRoomOnce() throws Exception {
        for (int round = 0; round < 5; round++) {
            long channel = channel("UTC");
            var go = new CountDownLatch(1);
            List<Integer> results = new ArrayList<>();
            try (var pool = Executors.newFixedThreadPool(4)) {
                List<Future<Integer>> futures = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    futures.add(pool.submit(() -> {
                        go.await(5, TimeUnit.SECONDS);
                        return create(channel, ApiTestSupport.uniqueKey("race"), "v2-media-3");
                    }));
                }
                go.countDown();
                for (var future : futures) {
                    results.add(future.get(30, TimeUnit.SECONDS));
                }
            }
            assertThat(results).containsOnlyOnce(201);
        }
    }

    @Test
    void otherPipelinesKeepNoDailyLimitAndUnknownOnesAreRefused() throws Exception {
        long channel = channel("UTC");
        assertThat(create(channel, ApiTestSupport.uniqueKey("old"), null)).isEqualTo(201);
        assertThat(create(channel, ApiTestSupport.uniqueKey("old"), null)).isEqualTo(201);
        assertThat(create(channel, ApiTestSupport.uniqueKey("new"), "v2-media-3")).isEqualTo(201);
        assertThat(create(channel, ApiTestSupport.uniqueKey("bad"), "v2-media-4")).isEqualTo(400);
    }

    private static com.aistudio.channel.ChannelSettings editorialSettings(String text) {
        return new com.aistudio.channel.ChannelSettings("SHORTS", 40, 60, 480, 720, null, null, null, null, true,
                java.util.Map.of("channelPrompts", java.util.Map.of("common", text, "stages", java.util.Map.of(
                        "SCENES", java.util.Map.of("mode", "OVERRIDE", "text", "omit repeated locations")))));
    }

    private long channel(String zone) {
        Actor actor = Actor.admin(ApiTestSupport.admin(accounts, jdbc).id());
        long channel = channels.create(ApiTestSupport.uniqueKey("daily-channel"), "en", zone, null, actor).channel().id();
        policies.create("CONTENT_TYPE", channel, "SHORTS", "LIFETIME", new BigDecimal("9000"), "UTC", null, actor);
        policies.create("CHANNEL", channel, null, "DAY", new BigDecimal("9000"), "UTC", null, actor);
        return channel;
    }

    private int create(long channel, String key, String pipeline) throws Exception {
        return mvc.perform(post("/api/v1/production-requests").with(ApiTestSupport.as(ApiTestSupport.admin(accounts, jdbc)))
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"channelId\":\"" + channel + "\",\"contentType\":\"SHORTS\""
                        + (pipeline == null ? "" : ",\"pipelineVersion\":\"" + pipeline + "\"") + "}"))
                .andReturn().getResponse().getStatus();
    }
}
