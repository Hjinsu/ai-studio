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
    @Autowired com.aistudio.shared.db.LockRetryingTransactions transactions;
    private static final ScriptVerdict.Issued E1 = issued("e1");
    private static final ScriptVerdict.Issued E2 = issued("e2");
    private static final ScriptVerdict.Issued E3 = issued("e3");
    private static final ScriptVerdict.Issued E4 = issued("e4");

    private static ScriptVerdict.Issued issued(String exchange) {
        return new ScriptVerdict.Issued(exchange, "reviewer", "p1");
    }

    @Test
    void aPassedScriptIsApprovedOnceAndOnlyThatExactScriptOpensTheGate() throws Exception {
        StepOwner owner = owner();
        var first = scripts.submit(owner, script("one"), EVIDENCE, E1);
        assertThat(scripts.submit(owner, script("one"), EVIDENCE, E1)).isEqualTo(first); // replay
        assertThatThrownBy(() -> scripts.submit(owner, script("two"), EVIDENCE, E1)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> scripts.requireApproved(owner.requestId(), first.scriptHash()))
                .isInstanceOf(ApiException.class);
        ScriptVerdict pass = verdict(Word.PASS, 92, first.scriptHash());
        assertThat(scripts.review(owner, E1, pass, true)).isEqualTo(Decision.APPROVED);
        assertThat(scripts.review(owner, E1, pass, true)).isEqualTo(Decision.APPROVED); // repeated delivery
        scripts.requireApproved(owner.requestId(), first.scriptHash());
        assertThatThrownBy(() -> scripts.requireApproved(owner.requestId(), "f".repeat(64)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> scripts.submit(owner, script("two"), EVIDENCE, E2)).isInstanceOf(ApiException.class);
        assertThat(count("production_script_approval", owner)).isEqualTo(1);
    }

    @Test
    void revisionsAreLimitedToTwoOverTheWholeRequestAndLateVerdictsAreOnlyRecorded() throws Exception {
        StepOwner owner = owner();
        var one = scripts.submit(owner, script("one"), EVIDENCE, E1);
        ScriptVerdict revise = verdict(Word.REVISE, 80, one.scriptHash());
        assertThat(scripts.review(owner, E1, revise, true)).isEqualTo(Decision.REVISION_REQUIRED);
        assertThat(scripts.review(owner, E1, revise, true)).isEqualTo(Decision.REVISION_REQUIRED); // not counted twice
        var two = scripts.submit(owner, script("two"), EVIDENCE, E2);
        // a different verdict for the decided, superseded revision is refused and never reaches the candidate
        assertThatThrownBy(() -> scripts.review(owner, E1, verdict(Word.PASS, 95, one.scriptHash()), true))
                .isInstanceOf(ApiException.class);
        assertThat(scripts.review(owner, E2, verdict(Word.REWRITE, 60, two.scriptHash()), true))
                .isEqualTo(Decision.REVISION_REQUIRED);
        var three = scripts.submit(owner, script("three"), EVIDENCE, E3);
        assertThat(scripts.review(owner, E3, verdict(Word.REVISE, 85, three.scriptHash()), true))
                .isEqualTo(Decision.HOLD_HUMAN); // two revisions used
        assertThatThrownBy(() -> scripts.submit(owner, script("four"), EVIDENCE, E4)).isInstanceOf(ApiException.class);
        assertThat(count("production_script_revision", owner)).isEqualTo(3);
        assertThat(count("production_script_approval", owner)).isZero();
    }

    /** 2026-12-10 (V30): with no SCRIPT attempt left, a script that still needs a revision goes to a person. */
    @Test
    void aScriptThatCanNoLongerBeRewrittenGoesToAPerson() throws Exception {
        StepOwner owner = owner();
        var one = scripts.submit(owner, script("one"), EVIDENCE, E1);
        assertThat(scripts.review(owner, E1, verdict(Word.REVISE, 80, one.scriptHash()), true))
                .isEqualTo(Decision.REVISION_REQUIRED);
        assertThat(transactions.execute(() -> scripts.holdUnrewritable(owner.requestId()))).isEqualTo(one.scriptHash());
        assertThat(jdbc.queryForObject("SELECT state FROM production_script_revision WHERE production_request_id = ?",
                String.class, owner.requestId())).isEqualTo("HOLD_HUMAN");
        assertThat(transactions.execute(() -> scripts.holdUnrewritable(owner.requestId()))).isNull();
        assertThatThrownBy(() -> scripts.submit(owner, script("two"), EVIDENCE, E2)).isInstanceOf(ApiException.class);
        assertThat(count("production_script_approval", owner)).isZero();

        StepOwner last = owner();
        Script script = script("last");
        String hash = com.aistudio.production.contract.PlanningJson.body(script).hash();
        assertThat(transactions.execute(() -> scripts.decide(last, script, EVIDENCE, E1,
                verdict(Word.REVISE, 86, hash), true, false))).isEqualTo(Decision.HOLD_HUMAN);
        assertThat(count("production_script_approval", last)).isZero();
    }

    /**
     * 2026-12-10 (V6, script-verdict-2): 80 points without a required fix pass on their own; one creative revision,
     * then a person decides, and a person may approve a low creative score; a failed server check is never approved.
     */
    @Test
    void theSecondPolicyPassesEightyNineAllowsOneRevisionAndLetsAPersonDecideTheRest() throws Exception {
        StepOwner owner = owner();
        var one = scripts.submit(owner, script("one"), EVIDENCE, issued2("v2a"));
        assertThat(scripts.review(owner, issued2("v2a"), verdict2(Word.PASS, 89, List.of(), one.scriptHash()), true))
                .isEqualTo(Decision.APPROVED);
        scripts.requireApproved(owner.requestId(), one.scriptHash());

        StepOwner second = owner();
        var first = scripts.submit(second, script("one"), EVIDENCE, issued2("v2b"));
        assertThat(scripts.review(second, issued2("v2b"),
                verdict2(Word.REVISE, 70, List.of("Tighten the opening"), first.scriptHash()), true))
                .isEqualTo(Decision.REVISION_REQUIRED);
        var rewritten = scripts.submit(second, script("two"), EVIDENCE, issued2("v2c"));
        assertThat(scripts.review(second, issued2("v2c"),
                verdict2(Word.REVISE, 60, List.of(), rewritten.scriptHash()), true))
                .isEqualTo(Decision.HOLD_HUMAN); // the one creative revision is used
        transactions.execute(() -> {
            scripts.decideHeld(second.requestId(), 1, rewritten.scriptHash(), true);
            return null;
        });
        scripts.requireApproved(second.requestId(), rewritten.scriptHash()); // a person approved a low score

        StepOwner required = owner();
        var pending = scripts.submit(required, script("one"), EVIDENCE, issued2("v2-required"));
        var mandatoryFixes = List.of("s1: unsupported causal claim");
        assertThat(scripts.review(required, issued2("v2-required"),
                verdict2(Word.REVISE, 60, mandatoryFixes, pending.scriptHash()), true))
                .isEqualTo(Decision.REVISION_REQUIRED);
        var unresolved = scripts.submit(required, script("two"), EVIDENCE, issued2("v2-unresolved"));
        assertThat(scripts.review(required, issued2("v2-unresolved"),
                verdict2(Word.REVISE, 60, mandatoryFixes, unresolved.scriptHash()), true))
                .isEqualTo(Decision.HOLD_HUMAN);
        assertThat(scripts.heldReviewFailures(required.requestId())).containsExactlyElementsOf(mandatoryFixes);
        assertThatThrownBy(() -> transactions.execute(() -> {
            scripts.decideHeld(required.requestId(), 1, unresolved.scriptHash(), true);
            return null;
        })).isInstanceOf(ApiException.class);
        assertThat(count("production_script_approval", required)).isZero();

        StepOwner failed = owner();
        var bad = scripts.submit(failed, script("one"), EVIDENCE, issued2("v2d"));
        assertThat(scripts.review(failed, issued2("v2d"), verdict2(Word.PASS, 95, List.of(), bad.scriptHash()), false))
                .isEqualTo(Decision.REVISION_REQUIRED); // the server check fails: rewrite, not approve
        var stillInvalid = scripts.submit(failed, script("two"), EVIDENCE, issued2("v2e"));
        assertThat(scripts.review(failed, issued2("v2e"),
                verdict2(Word.PASS, 95, List.of(), stillInvalid.scriptHash()), false))
                .isEqualTo(Decision.BLOCKED);
        assertThat(count("production_script_approval", failed)).isZero();
        var policy = jdbc.queryForObject("SELECT policy_version FROM production_script_revision "
                + "WHERE production_request_id = ? AND revision_no = 2", String.class, failed.requestId());
        assertThat(policy).isEqualTo(ScriptVerdict.POLICY_2);
    }

    @Test
    void v8SelectsTheHighestEligibleStoredDraftAndPreservesBothReviews() throws Exception {
        StepOwner owner = owner();
        Script original = script("original");
        Script rewrite = script("rewrite");
        var first = ScriptVerdict.Issued.worker(101, "codex", ScriptVerdict.POLICY_3);
        var second = ScriptVerdict.Issued.worker(102, "codex", ScriptVerdict.POLICY_3);
        assertThat(transactions.execute(() -> scripts.decide(owner, original, EVIDENCE, first,
                v8Review(original, 78, List.of()), true, true))).isEqualTo(Decision.REVISION_REQUIRED);
        assertThat(transactions.execute(() -> scripts.decide(owner, rewrite, EVIDENCE, second,
                v8Review(rewrite, 85, List.of("Correct a required finding")), true, true)))
                .isEqualTo(Decision.HOLD_HUMAN);
        assertThat(transactions.execute(() -> scripts.selectV8Fallback(owner, EVIDENCE, candidate -> false))).isNull();
        var selected = transactions.execute(() -> scripts.selectV8Fallback(owner, EVIDENCE, candidate -> true));
        assertThat(selected.exchangeId()).isEqualTo(101);
        scripts.requireApproved(owner.requestId(), com.aistudio.production.contract.PlanningJson.body(original).hash());
        assertThat(scripts.history(owner.requestId())).extracting(ScriptApprovalMapper.History::decision)
                .containsExactly("REVISION_REQUIRED", "APPROVED", "HOLD_HUMAN");
    }

    private static ScriptVerdict v8Review(Script script, int score, List<String> required) {
        return new ScriptVerdict(Word.REVISE, score, scores(score), List.of(), required, List.of(), "codex",
                ScriptVerdict.POLICY_3, com.aistudio.production.contract.PlanningJson.body(script).hash(), EVIDENCE);
    }

    private static ScriptVerdict.Issued issued2(String exchange) {
        return new ScriptVerdict.Issued(exchange, "reviewer", ScriptVerdict.POLICY_2);
    }

    private static ScriptVerdict verdict2(Word word, int score, List<String> required, String hash) {
        return new ScriptVerdict(word, score, scores(score), List.of(), required, List.of("Optional polish"),
                "reviewer", ScriptVerdict.POLICY_2, hash, EVIDENCE);
    }

    /** I-RV-03: A, then B, then A again. What was issued for an earlier A says nothing about the new A. */
    @Test
    void aVerdictOfAnEarlierRevisionNeverCountsForALaterOneWithTheSameText() throws Exception {
        StepOwner owner = owner();
        var first = scripts.submit(owner, script("A"), EVIDENCE, E1);
        assertThat(scripts.review(owner, E1, verdict(Word.REVISE, 80, first.scriptHash()), true))
                .isEqualTo(Decision.REVISION_REQUIRED);
        var second = scripts.submit(owner, script("B"), EVIDENCE, E2);
        assertThat(scripts.review(owner, E2, verdict(Word.REVISE, 80, second.scriptHash()), true))
                .isEqualTo(Decision.REVISION_REQUIRED);
        var third = scripts.submit(owner, script("A"), EVIDENCE, E3);
        assertThat(third.scriptHash()).isEqualTo(first.scriptHash());
        assertThat(third.revisionNo()).isEqualTo(3);
        ScriptVerdict pass = verdict(Word.PASS, 95, third.scriptHash());
        // a PASS of the first A, under its own exchange or an exchange that never submitted a script
        assertThatThrownBy(() -> scripts.review(owner, E1, pass, true)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> scripts.review(owner, E4, pass, true)).isInstanceOf(ApiException.class);
        assertThat(transactions.<Boolean>execute(() -> scripts.recordLate(owner, E4, pass))).isFalse();
        // the issued review, but by another reviewer or under another policy
        for (var wrong : List.of(new ScriptVerdict(Word.PASS, 95, scores(95), List.of(), List.of(), "other", "p1",
                third.scriptHash(), EVIDENCE), new ScriptVerdict(Word.PASS, 95, scores(95), List.of(), List.of(),
                "reviewer", "p2", third.scriptHash(), EVIDENCE))) {
            assertThatThrownBy(() -> scripts.review(owner, E3, wrong, true)).isInstanceOf(ApiException.class);
        }
        assertThatThrownBy(() -> scripts.review(owner, new ScriptVerdict.Issued("e3", "reviewer", "p2"), pass, true))
                .isInstanceOf(ApiException.class);
        assertThat(count("production_script_approval", owner)).isZero();
        assertThat(scripts.latest(owner.requestId()).state()).isEqualTo("CANDIDATE");
        assertThat(scripts.review(owner, E3, pass, true)).isEqualTo(Decision.APPROVED);
        assertThat(jdbc.queryForObject("SELECT r.revision_no FROM production_script_approval a JOIN "
                + "production_script_revision r ON r.id = a.script_revision_id WHERE a.production_request_id = ?",
                Integer.class, owner.requestId())).isEqualTo(3);
    }

    @Test
    void theServerDecidesNotTheReviewersWord() throws Exception {
        assertThat(decide(Word.PASS, 89, true)).isEqualTo(Decision.REVISION_REQUIRED);
        assertThat(decide(Word.PASS, 90, true)).isEqualTo(Decision.APPROVED);
        assertThat(decide(Word.PASS, 90, false)).isEqualTo(Decision.REVISION_REQUIRED); // deterministic review failed
        assertThat(decide(Word.BLOCK, 95, true)).isEqualTo(Decision.BLOCKED);
        assertThat(decide(Word.UNCERTAIN, 95, true)).isEqualTo(Decision.HOLD_HUMAN);
        StepOwner owner = owner();
        var one = scripts.submit(owner, script("one"), EVIDENCE, E1);
        var wrongSum = new ScriptVerdict(Word.PASS, 95, scores(94), List.of(), List.of(), "reviewer", "p1",
                one.scriptHash(), EVIDENCE);
        assertThat(scripts.review(owner, E1, wrongSum, true)).isEqualTo(Decision.HOLD_HUMAN);
        StepOwner other = owner();
        var two = scripts.submit(other, script("one"), EVIDENCE, E1);
        var issue = new ScriptVerdict(Word.PASS, 95, scores(95), List.of("unsafe"), List.of(), "reviewer", "p1",
                two.scriptHash(), EVIDENCE);
        assertThat(scripts.review(other, E1, issue, true)).isEqualTo(Decision.BLOCKED);
    }

    @Test
    void foreignHashesStaleLeasesAndOtherPipelinesAreRefused() throws Exception {
        StepOwner owner = owner();
        var one = scripts.submit(owner, script("one"), EVIDENCE, E1);
        assertThatThrownBy(() -> scripts.review(owner, E1, verdict(Word.PASS, 95, "f".repeat(64)), true))
                .isInstanceOf(ApiException.class);
        var stale = new StepOwner(owner.requestId(), owner.stepId(), "test-worker", 2);
        assertThatThrownBy(() -> scripts.review(stale, E1, verdict(Word.PASS, 95, one.scriptHash()), true))
                .isInstanceOf(ApiException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_script_verdict v JOIN production_script_revision r "
                + "ON r.id = v.script_revision_id WHERE r.production_request_id = ?", Integer.class, owner.requestId()))
                .isZero();
        jdbc.update("UPDATE production_request SET pipeline_version = 'v2-fixed-1' WHERE id = ?", owner.requestId());
        assertThatThrownBy(() -> scripts.submit(owner, script("two"), EVIDENCE, E2)).isInstanceOf(ApiException.class);
    }

    @Test
    void concurrentReviewsDecideOnceAndTheDatabaseKeepsHistory() throws Exception {
        for (int round = 0; round < 10; round++) {
            StepOwner owner = owner();
            var one = scripts.submit(owner, script("one"), EVIDENCE, E1);
            var go = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2)) {
                Future<Object> a = pool.submit(() -> {
                    go.await(5, TimeUnit.SECONDS);
                    return outcome(owner, verdict(Word.PASS, 95, one.scriptHash()));
                });
                Future<Object> b = pool.submit(() -> {
                    go.await(5, TimeUnit.SECONDS);
                    return outcome(owner, verdict(Word.REVISE, 80, one.scriptHash()));
                });
                go.countDown();
                List<Object> both = List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
                assertThat(both).containsOnlyOnce("REFUSED");
                assertThat(count("production_script_approval", owner))
                        .isEqualTo(both.contains(Decision.APPROVED) ? 1 : 0);
            }
            assertThatThrownBy(() -> jdbc.update("UPDATE production_script_revision SET evidence_sha256 = ? WHERE "
                    + "production_request_id = ?", "0".repeat(64), owner.requestId())).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbc.update("UPDATE production_script_revision SET state = 'CANDIDATE' WHERE "
                    + "production_request_id = ?", owner.requestId())).isInstanceOf(DataAccessException.class);
        }
    }

    private Object outcome(StepOwner owner, ScriptVerdict verdict) {
        try {
            return scripts.review(owner, E1, verdict, true);
        } catch (ApiException conflict) {
            return "REFUSED";
        }
    }

    private Decision decide(Word word, int score, boolean serverPassed) throws Exception {
        StepOwner owner = owner();
        var one = scripts.submit(owner, script("one"), EVIDENCE, E1);
        return scripts.review(owner, E1, verdict(word, score, one.scriptHash()), serverPassed);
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
