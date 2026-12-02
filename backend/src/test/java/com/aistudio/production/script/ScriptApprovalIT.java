package com.aistudio.production.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessException;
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
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionPlanning.Segment;
import com.aistudio.production.script.ScriptVerdict.Decision;
import com.aistudio.production.script.ScriptVerdict.Word;
import com.aistudio.security.AdminAccountService;
import com.aistudio.shared.api.ApiException;

/** ADR-094 on a real MariaDB: revisions, verdicts, the cumulative limit (U6/U7) and the approval gate. */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ScriptApprovalIT {
    private static final TestDatabases.TestDatabase DB = TestDatabases.create();
    private static final String EVIDENCE = "e".repeat(64);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        DB.register(registry);
    }

    @Autowired MockMvc mvc;
    @Autowired AdminAccountService accounts;
    @Autowired ChannelService channels;
    @Autowired JdbcTemplate jdbc;
    @Autowired BudgetPolicyService policies;
    @Autowired ScriptApprovalService scripts;

    @Test
    void aPassedScriptIsApprovedOnceAndOnlyThatExactScriptOpensTheGate() throws Exception {
        StepOwner owner = owner();
        var first = scripts.submit(owner, script("one"), EVIDENCE);
        assertThat(scripts.submit(owner, script("one"), EVIDENCE)).isEqualTo(first); // replay
        assertThatThrownBy(() -> scripts.requireApproved(owner.requestId(), first.scriptHash()))
                .isInstanceOf(ApiException.class);
        ScriptVerdict pass = verdict(Word.PASS, 92, first.scriptHash());
        assertThat(scripts.review(owner, pass, true)).isEqualTo(Decision.APPROVED);
        assertThat(scripts.review(owner, pass, true)).isEqualTo(Decision.APPROVED); // repeated delivery
        scripts.requireApproved(owner.requestId(), first.scriptHash());
        assertThatThrownBy(() -> scripts.requireApproved(owner.requestId(), "f".repeat(64)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> scripts.submit(owner, script("two"), EVIDENCE)).isInstanceOf(ApiException.class);
        assertThat(count("production_script_approval", owner)).isEqualTo(1);
    }

    @Test
    void revisionsAreLimitedToTwoOverTheWholeRequestAndLateVerdictsAreOnlyRecorded() throws Exception {
        StepOwner owner = owner();
        var one = scripts.submit(owner, script("one"), EVIDENCE);
        ScriptVerdict revise = verdict(Word.REVISE, 80, one.scriptHash());
        assertThat(scripts.review(owner, revise, true)).isEqualTo(Decision.REVISION_REQUIRED);
        assertThat(scripts.review(owner, revise, true)).isEqualTo(Decision.REVISION_REQUIRED); // not counted twice
        var two = scripts.submit(owner, script("two"), EVIDENCE);
        // a verdict of the superseded revision arrives late from another reviewer
        ScriptVerdict late = new ScriptVerdict(Word.PASS, 95, scores(95), List.of(), List.of(), "other", "p1",
                one.scriptHash(), EVIDENCE);
        assertThat(scripts.review(owner, late, true)).isEqualTo(Decision.NOT_APPLIED);
        assertThat(scripts.review(owner, verdict(Word.REWRITE, 60, two.scriptHash()), true))
                .isEqualTo(Decision.REVISION_REQUIRED);
        var three = scripts.submit(owner, script("three"), EVIDENCE);
        assertThat(scripts.review(owner, verdict(Word.REVISE, 85, three.scriptHash()), true))
                .isEqualTo(Decision.HOLD_HUMAN); // two revisions used
        assertThatThrownBy(() -> scripts.submit(owner, script("four"), EVIDENCE)).isInstanceOf(ApiException.class);
        assertThat(count("production_script_revision", owner)).isEqualTo(3);
        assertThat(count("production_script_approval", owner)).isZero();
    }

    @Test
    void theServerDecidesNotTheReviewersWord() throws Exception {
        assertThat(decide(Word.PASS, 89, true)).isEqualTo(Decision.REVISION_REQUIRED);
        assertThat(decide(Word.PASS, 90, true)).isEqualTo(Decision.APPROVED);
        assertThat(decide(Word.PASS, 90, false)).isEqualTo(Decision.REVISION_REQUIRED); // deterministic review failed
        assertThat(decide(Word.BLOCK, 95, true)).isEqualTo(Decision.BLOCKED);
        assertThat(decide(Word.UNCERTAIN, 95, true)).isEqualTo(Decision.HOLD_HUMAN);
        StepOwner owner = owner();
        var one = scripts.submit(owner, script("one"), EVIDENCE);
        var wrongSum = new ScriptVerdict(Word.PASS, 95, scores(94), List.of(), List.of(), "reviewer", "p1",
                one.scriptHash(), EVIDENCE);
        assertThat(scripts.review(owner, wrongSum, true)).isEqualTo(Decision.HOLD_HUMAN);
        StepOwner other = owner();
        var two = scripts.submit(other, script("one"), EVIDENCE);
        var issue = new ScriptVerdict(Word.PASS, 95, scores(95), List.of("unsafe"), List.of(), "reviewer", "p1",
                two.scriptHash(), EVIDENCE);
        assertThat(scripts.review(other, issue, true)).isEqualTo(Decision.BLOCKED);
    }

    @Test
    void foreignHashesStaleLeasesAndOtherPipelinesAreRefused() throws Exception {
        StepOwner owner = owner();
        var one = scripts.submit(owner, script("one"), EVIDENCE);
        assertThatThrownBy(() -> scripts.review(owner, verdict(Word.PASS, 95, "f".repeat(64)), true))
                .isInstanceOf(ApiException.class);
        var stale = new StepOwner(owner.requestId(), owner.stepId(), "test-worker", 2);
        assertThatThrownBy(() -> scripts.review(stale, verdict(Word.PASS, 95, one.scriptHash()), true))
                .isInstanceOf(ApiException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_script_verdict v JOIN production_script_revision r "
                + "ON r.id = v.script_revision_id WHERE r.production_request_id = ?", Integer.class, owner.requestId()))
                .isZero();
        jdbc.update("UPDATE production_request SET pipeline_version = 'v2-fixed-1' WHERE id = ?", owner.requestId());
        assertThatThrownBy(() -> scripts.submit(owner, script("two"), EVIDENCE)).isInstanceOf(ApiException.class);
    }

    @Test
    void concurrentReviewsDecideOnceAndTheDatabaseKeepsHistory() throws Exception {
        for (int round = 0; round < 10; round++) {
            StepOwner owner = owner();
            var one = scripts.submit(owner, script("one"), EVIDENCE);
            var go = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2)) {
                Future<Decision> a = pool.submit(() -> {
                    go.await(5, TimeUnit.SECONDS);
                    return scripts.review(owner, verdict(Word.PASS, 95, one.scriptHash()), true);
                });
                Future<Decision> b = pool.submit(() -> {
                    go.await(5, TimeUnit.SECONDS);
                    return scripts.review(owner, new ScriptVerdict(Word.REVISE, 80, scores(80), List.of(), List.of(),
                            "other", "p1", one.scriptHash(), EVIDENCE), true);
                });
                go.countDown();
                List<Decision> both = List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
                assertThat(both).containsOnlyOnce(Decision.NOT_APPLIED);
                assertThat(count("production_script_approval", owner))
                        .isEqualTo(both.contains(Decision.APPROVED) ? 1 : 0);
            }
            assertThatThrownBy(() -> jdbc.update("UPDATE production_script_revision SET evidence_sha256 = ? WHERE "
                    + "production_request_id = ?", "0".repeat(64), owner.requestId())).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbc.update("UPDATE production_script_revision SET state = 'CANDIDATE' WHERE "
                    + "production_request_id = ?", owner.requestId())).isInstanceOf(DataAccessException.class);
        }
    }

    private Decision decide(Word word, int score, boolean serverPassed) throws Exception {
        StepOwner owner = owner();
        var one = scripts.submit(owner, script("one"), EVIDENCE);
        return scripts.review(owner, verdict(word, score, one.scriptHash()), serverPassed);
    }

    private static ScriptVerdict verdict(Word word, int score, String hash) {
        return new ScriptVerdict(word, score, scores(score), List.of(), List.of(), "reviewer", "p1", hash, EVIDENCE);
    }

    /** Any split of the total inside the seven maxima. */
    private static Map<String, Integer> scores(int total) {
        Map<String, Integer> scores = new HashMap<>();
        int left = total;
        for (var entry : ScriptVerdict.MAXIMUM.entrySet()) {
            int value = Math.min(left, entry.getValue());
            scores.put(entry.getKey(), value);
            left -= value;
        }
        return scores;
    }

    private static Script script(String text) {
        return new Script("en", List.of(new Segment("S1", text, List.of())), List.of("S1"), 1000, "t1", "intent");
    }

    private long count(String table, StepOwner owner) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE production_request_id = ?", Long.class,
                owner.requestId());
    }

    private StepOwner owner() throws Exception {
        var admin = ApiTestSupport.admin(accounts, jdbc);
        Actor actor = Actor.admin(admin.id());
        if (jdbc.queryForObject("SELECT COUNT(*) FROM budget_policy WHERE scope = 'SYSTEM'", Integer.class) == 0) {
            policies.create("SYSTEM", null, null, "DAY", new BigDecimal("100000"), "UTC", null, actor);
            policies.create("SYSTEM", null, null, "MONTH", new BigDecimal("100000"), "UTC", null, actor);
        }
        long channel = channels.create(ApiTestSupport.uniqueKey("script-channel"), "en", "UTC", null, actor)
                .channel().id();
        policies.create("CONTENT_TYPE", channel, "SHORTS", "LIFETIME", new BigDecimal("100"), "UTC", null, actor);
        policies.create("CHANNEL", channel, null, "DAY", new BigDecimal("500"), "UTC", null, actor);
        String key = ApiTestSupport.uniqueKey("script-request");
        mvc.perform(post("/api/v1/production-requests").with(ApiTestSupport.as(admin)).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channelId\":\"" + channel + "\",\"contentType\":\"SHORTS\"}"))
                .andExpect(status().isCreated());
        long id = jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = ?", Long.class, key);
        jdbc.update("DELETE FROM production_discovery WHERE production_request_id = ?", id);
        jdbc.update("UPDATE production_request SET pipeline_version = 'v2-media-3', status = 'RUNNING', "
                + "lease_owner = 'test-worker', lease_epoch = 1, lease_until = UTC_TIMESTAMP(6) + INTERVAL 5 MINUTE "
                + "WHERE id = ?", id);
        long step = jdbc.queryForObject("SELECT id FROM production_step WHERE production_request_id = ? "
                + "AND stage = 'SCRIPT'", Long.class, id);
        jdbc.update("UPDATE production_step SET status = 'RUNNING' WHERE id = ?", step);
        return new StepOwner(id, step, "test-worker", 1);
    }
}
