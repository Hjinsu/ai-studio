package com.aistudio.production.cost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import com.aistudio.budget.BudgetControlService;
import com.aistudio.budget.BudgetPolicyService;
import com.aistudio.channel.ChannelService;
import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.EffectKey;
import com.aistudio.production.contract.ProductionCostPort;
import com.aistudio.production.contract.ProductionCostPort.Evidence;
import com.aistudio.production.contract.ProductionCostPort.Outcome;
import com.aistudio.production.contract.ProductionCostPort.PricedRequest;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.cost.EffectAttemptService.Call;
import com.aistudio.production.cost.EffectAttemptService.Kind;
import com.aistudio.production.cost.EffectAttemptService.Observation;
import com.aistudio.production.cost.EffectAttemptService.Result;
import com.aistudio.production.cost.EffectAttemptService.Review;
import com.aistudio.production.cost.EffectAttemptService.Status;
import com.aistudio.production.cost.EffectAttemptService.Target;
import com.aistudio.security.AdminAccountService;
import com.aistudio.shared.api.ApiException;

/** ADR-093 attempts on a real MariaDB: authorization constraints, permit races, execution basis and UNKNOWN isolation. */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EffectAttemptIT {
    private static final TestDatabases.TestDatabase DB = TestDatabases.create();
    private static final String REVISION = "a".repeat(64);
    private static final String INPUT = "b".repeat(64);
    private static final String DETAIL = "c".repeat(64);
    private static final String PROOF = "d".repeat(64);
    private static final BigDecimal TEN = BigDecimal.TEN;
    private static final Target IMAGE = new Target("image:S1#1", 1, 1);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        DB.register(registry);
    }

    @Autowired MockMvc mvc;
    @Autowired AdminAccountService accounts;
    @Autowired ChannelService channels;
    @Autowired BudgetPolicyService policies;
    @Autowired BudgetControlService control;
    @Autowired JdbcTemplate jdbc;
    @Autowired ProductionCostPort costs;
    @Autowired EffectAttemptService attempts;
    private final AtomicInteger sends = new AtomicInteger();

    @BeforeAll
    void globalPolicies() throws Exception {
        Actor actor = Actor.admin(ApiTestSupport.admin(accounts, jdbc).id());
        policies.create("SYSTEM", null, null, "DAY", new BigDecimal("100000"), "UTC", null, actor);
        policies.create("SYSTEM", null, null, "MONTH", new BigDecimal("100000"), "UTC", null, actor);
    }

    @BeforeEach
    void enableSpending() throws Exception {
        sends.set(0);
        if (!control.get().spendingEnabled()) {
            control.setSpending(true, "attempt test", control.get().version(),
                    Actor.admin(ApiTestSupport.admin(accounts, jdbc).id()));
        }
    }

    @Test
    void preReferenceVideoInputDoesNotOverwriteOrResendAnExistingReceipt() throws Exception {
        StepOwner owner = owner();
        var target = new Target("video:A", 1, 1);
        var shot = new ProductionSpec.Shot("A", List.of("S1"), "a field", "slow push", List.of(), List.of(), 0);
        String image = "e".repeat(64);
        // videoInput at eb335d4, before reference hashes became part of the video identity.
        String oldInput = CanonicalJson.sha256(Map.of("kind", "video", "prompt", shot.videoPrompt(),
                "mustNot", shot.mustNot(), "image", image, "seconds", 5));
        String newInput = ProductionSpec.videoInput(shot, image, 5, List.of());
        assertThat(newInput).isNotEqualTo(oldInput);
        Result receipt = execute(owner, target, oldInput, executed());
        attempts.apply(owner, receipt.operationId());
        assertThatThrownBy(() -> execute(owner, target, newInput, executed())).isInstanceOf(ApiException.class);
        assertThat(execute(owner, target, oldInput, executed())).isEqualTo(receipt);
        assertThat(sends.get()).isEqualTo(1);
    }

    @Test
    void qualityRejectionIsRegeneratedUpToTheApprovedLimitAndAPassNever() throws Exception {
        StepOwner owner = owner();
        Target target = IMAGE;
        for (int retry = 1; retry <= 3; retry++) {
            assertThat(target).isEqualTo(new Target("image:S1#1", 1, retry));
            Result done = run(owner, target, executed());
            assertThat(done.outcome()).isEqualTo(Outcome.RESULT_ADOPTED);
            attempts.apply(owner, done.operationId());
            Target from = target;
            assertThatThrownBy(() -> next(owner, Kind.QUALITY_RETRY, from)).isInstanceOf(ApiException.class); // no verdict
            attempts.recordVerdict(owner, done.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL);
            if (retry == 3) {
                assertThatThrownBy(() -> next(owner, Kind.QUALITY_RETRY, from)).isInstanceOf(ApiException.class);
            } else {
                target = next(owner, Kind.QUALITY_RETRY, from);
                assertThat(next(owner, Kind.QUALITY_RETRY, from)).isEqualTo(target); // repeated submission
            }
        }
        assertThat(sends).hasValue(3);
        assertThat(count("production_effect_authorization", owner)).isEqualTo(2);
        assertThat(recognized(owner)).isEqualByComparingTo("30");

        StepOwner passed = owner();
        Result done = run(passed, IMAGE, executed());
        attempts.apply(passed, done.operationId());
        attempts.recordVerdict(passed, done.operationId(), attempts.policyGeneration(), Review.PASS, DETAIL);
        // a second, different verdict for the same result and conditions never replaces the adopted one
        assertThat(attempts.recordVerdict(passed, done.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL)).isEqualTo(Review.PASS);
        assertThatThrownBy(() -> next(passed, Kind.QUALITY_RETRY, IMAGE)).isInstanceOf(ApiException.class);
        assertThat(count("production_effect_authorization", passed)).isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"ifnova-expert-prompts-8-1", "ifnova-expert-prompts-8-2"})
    void v8RetainsLowPassingMediaAndRanksEqualScoresByFirstAttempt(String version) throws Exception {
        StepOwner owner = owner();
        var profile = com.aistudio.production.contract.PlanningJson.encode(Map.of("prompts", Map.of("expertPrompts",
                Map.of("version", version))));
        jdbc.update("""
                INSERT INTO production_media_item (production_request_id, production_step_id, target_key, generation,
                    ordinal, kind, input_json, input_sha256, state, lease_epoch, created_at, updated_at)
                VALUES (?, ?, 'PROFILE', 1, 0, 'PROFILE', ?, ?, 'APPLIED', 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, owner.requestId(), owner.stepId(), profile.json(), profile.hash());
        Target current = IMAGE;
        long first = 0;
        for (int score : List.of(78, 78, 62)) {
            Result result = run(owner, current, executed());
            attempts.apply(owner, result.operationId());
            assertThat(attempts.recordScoredVision(owner, result.operationId(), attempts.policyGeneration(),
                    Review.PASS, CanonicalJson.sha256Hex("{}"), score, "{}")).isEqualTo(Review.PASS);
            if (first == 0) {
                first = result.operationId();
            }
            assertThat(attempts.bestScored(owner, current, INPUT).result().operationId()).isEqualTo(first);
            if (current.retry() < 3) {
                current = next(owner, Kind.QUALITY_RETRY, current);
            }
        }
        Target exhausted = current;
        assertThatThrownBy(() -> next(owner, Kind.QUALITY_RETRY, exhausted)).isInstanceOf(ApiException.class);
        assertThat(sends).hasValue(3);
        assertThat(recognized(owner)).isEqualByComparingTo("30");
    }

    @Test
    void anUncertainVerdictIsNotARejectionAndAClipAllowsOneRegeneration() throws Exception {
        StepOwner owner = owner();
        Result done = run(owner, IMAGE, executed());
        attempts.apply(owner, done.operationId());
        attempts.recordVerdict(owner, done.operationId(), attempts.policyGeneration(), Review.UNCERTAIN, DETAIL);
        assertThatThrownBy(() -> next(owner, Kind.QUALITY_RETRY, IMAGE)).isInstanceOf(ApiException.class);

        Target clip = new Target("video:S1#1", 1, 1);
        for (int i = 0; i < 2; i++) {
            Result clipDone = run(owner, clip, executed());
            attempts.apply(owner, clipDone.operationId());
            attempts.recordVerdict(owner, clipDone.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL);
            if (i == 0) {
                clip = next(owner, Kind.QUALITY_RETRY, clip);
            }
        }
        Target last = clip;
        assertThatThrownBy(() -> next(owner, Kind.QUALITY_RETRY, last)).isInstanceOf(ApiException.class);
    }

    @Test
    void concurrentAuthorizationAndExecutionOfOneRejectionSpendOnce() throws Exception {
        StepOwner owner = owner();
        Result done = run(owner, IMAGE, executed());
        attempts.apply(owner, done.operationId());
        attempts.recordVerdict(owner, done.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL);
        List<Object> results = race(6, () -> next(owner, Kind.QUALITY_RETRY, IMAGE));
        assertThat(results).allMatch(new Target("image:S1#1", 1, 2)::equals);
        assertThat(count("production_effect_authorization", owner)).isEqualTo(1);
        sends.set(0);
        race(6, () -> run(owner, new Target("image:S1#1", 1, 2), executed()));
        assertThat(sends).hasValue(1);
        assertThat(count("provider_operation", owner)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT reservation_id) FROM provider_operation "
                + "WHERE production_request_id = ?", Long.class, owner.requestId())).isEqualTo(2);
    }

    @Test
    void inputChangeBeforeReservationCreatesOneSuccessorAndRetiresTheOldAttempt() throws Exception {
        StepOwner owner = owner();
        // nothing was ever reserved for (1,1): the previous operation is NULL and must still be unique
        String changed = "e".repeat(64);
        List<Object> results = race(4, () -> attempts.authorize(owner, Kind.INPUT_CHANGE, IMAGE, "plan-2", changed, TEN,
                BigDecimal.ZERO));
        assertThat(results).allMatch(new Target("image:S1#1", 2, 1)::equals);
        assertThat(count("production_effect_authorization", owner)).isEqualTo(1);
        assertThatThrownBy(() -> attempts.authorize(owner, Kind.INPUT_CHANGE, IMAGE, "plan-3", changed, TEN,
                BigDecimal.ZERO)).isInstanceOf(ApiException.class);
        assertThat(run(owner, IMAGE, executed()).status()).isEqualTo(Status.REJECTED);
        assertThat(execute(owner, new Target("image:S1#1", 2, 1), INPUT, executed()).status())
                .isEqualTo(Status.REJECTED); // input differs from the authorized one
        Result done = execute(owner, new Target("image:S1#1", 2, 1), changed, executed());
        assertThat(done.status()).isEqualTo(Status.SETTLED);
        attempts.apply(owner, done.operationId());
        // one upstream change serves several logical targets, once each
        assertThat(attempts.authorize(owner, Kind.INPUT_CHANGE, new Target("image:S2#1", 1, 1), "plan-2", changed, TEN,
                BigDecimal.ZERO)).isNotNull();
        assertThat(sends).hasValue(1);
    }

    @Test
    void inputChangeClosesAnUnsentReservationAndLimitsSurviveGenerations() throws Exception {
        StepOwner owner = owner();
        Result first = run(owner, IMAGE, executed());
        attempts.apply(owner, first.operationId());
        attempts.recordVerdict(owner, first.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL);
        Target second = next(owner, Kind.QUALITY_RETRY, IMAGE);
        Result secondDone = run(owner, second, executed());
        attempts.apply(owner, secondDone.operationId());
        attempts.recordVerdict(owner, secondDone.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL);
        Target third = attempts.authorize(owner, Kind.INPUT_CHANGE, second, "plan-2", "e".repeat(64), TEN, BigDecimal.ZERO);
        assertThat(third).isEqualTo(new Target("image:S1#1", 2, 1));
        Result thirdDone = execute(owner, third, "e".repeat(64), executed());
        attempts.apply(owner, thirdDone.operationId());
        attempts.recordVerdict(owner, thirdDone.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL);
        Target fourth = next(owner, Kind.QUALITY_RETRY, third); // second and last quality retry of this target
        assertThat(fourth).isEqualTo(new Target("image:S1#1", 2, 2));

        // reserved but never sent: spending is switched off between reservation and permit
        control.setSpending(false, "switch off", control.get().version(), actor());
        assertThat(execute(owner, fourth, "e".repeat(64), executed()).status()).isEqualTo(Status.REJECTED);
        control.setSpending(true, "switch on", control.get().version(), actor());
        Target other = new Target("image:S3#1", 1, 1);
        reserveOnly(owner, other);
        Target changed = attempts.authorize(owner, Kind.INPUT_CHANGE, other, "plan-3", "f".repeat(64), TEN, BigDecimal.ZERO);
        assertThat(changed).isEqualTo(new Target("image:S3#1", 2, 1));
        assertThat(jdbc.queryForMap("SELECT receipt_outcome, execution_basis, dispatched_at FROM provider_operation "
                + "WHERE production_request_id = ? AND logical_target = 'image:S3#1'", owner.requestId()))
                .containsEntry("receipt_outcome", "NOT_EXECUTED").containsEntry("execution_basis", "NEVER_DISPATCHED")
                .containsEntry("dispatched_at", null);
        assertThat(sends).hasValue(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN", "ACCEPTED", "CANCELLED", "THROWS", "NULL", "REJECTION", "INTERNAL_ID"})
    void withoutAnExecutionBasisNothingIsSettledAndTheWholeRequestIsBlocked(String scenario) throws Exception {
        StepOwner owner = owner();
        var call = call(IMAGE, INPUT);
        EffectAttemptService.Sender sender = id -> {
            sends.incrementAndGet();
            return switch (scenario) {
                case "UNKNOWN" -> new Observation.Unknown(null, "TIMEOUT");
                case "ACCEPTED" -> new Observation.Accepted("prov-1", "QUEUED");
                case "CANCELLED" -> new Observation.Unknown("prov-1", "COMPLETED_WITH_ERROR");
                case "REJECTION" -> new Observation.DocumentedRejection("v1", PROOF, "http 500");
                case "INTERNAL_ID" -> new Observation.ExecutedFailed("fal-op-" + id, "422", null, PROOF, "http 422");
                case "NULL" -> null;
                default -> throw new IllegalStateException("socket closed");
            };
        };
        if (scenario.equals("INTERNAL_ID")) {
            assertThatThrownBy(() -> attempts.execute(owner, call, sender)).isInstanceOf(ApiException.class);
        } else {
            assertThat(attempts.execute(owner, call, sender).status()).isIn(Status.RECOVERY_REQUIRED, Status.WAITING);
        }
        assertThat(jdbc.queryForMap("SELECT receipt_at, execution_basis FROM provider_operation "
                + "WHERE production_request_id = ?", owner.requestId())).containsEntry("receipt_at", null)
                .containsEntry("execution_basis", null);
        assertThat(reserved(owner)).isEqualByComparingTo("10");
        // same attempt, other target, changed input, approval, restart: nothing is sent
        assertThat(attempts.execute(owner, call, sender).status()).isEqualTo(Status.RECOVERY_REQUIRED);
        assertThat(run(owner, new Target("image:S2#1", 1, 1), executed()).status()).isEqualTo(Status.REJECTED);
        assertThatThrownBy(() -> attempts.authorize(owner, Kind.INPUT_CHANGE, IMAGE, "plan-2", "e".repeat(64), TEN,
                BigDecimal.ZERO)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> attempts.authorize(owner, Kind.RECOVERY_RETRY, IMAGE, "approval-1", null, TEN,
                BigDecimal.ZERO)).isInstanceOf(ApiException.class);
        jdbc.update("UPDATE production_request SET lease_epoch = 2, lease_owner = 'restarted' WHERE id = ?",
                owner.requestId());
        var restarted = new StepOwner(owner.requestId(), owner.stepId(), "restarted", 2);
        assertThat(attempts.execute(restarted, call, sender).status()).isEqualTo(Status.RECOVERY_REQUIRED);
        assertThat(sends).hasValue(1);

        // free-text non-execution of the earlier contract does not reach these operations
        long id = operation(owner, "image:S1#1", 1, 1);
        assertThatThrownBy(() -> costs.reconcile(id, "note", new Evidence(Outcome.NOT_EXECUTED, null, "KRW",
                BigDecimal.ZERO, null, null, "operator says nothing ran"))).isInstanceOf(ApiException.class);
        // a late provider result resolves it, settles once and reopens the request after application
        Result late = attempts.observe(restarted, id, new Observation.Executed("prov-1", "COMPLETED", "ref", "9".repeat(64),
                new BigDecimal("7"), PROOF, "result verified"));
        assertThat(late.status()).isEqualTo(Status.SETTLED);
        assertThat(attempts.observe(restarted, id, new Observation.Executed("prov-1", "COMPLETED", "ref", "9".repeat(64),
                new BigDecimal("7"), PROOF, "result verified")).status()).isEqualTo(Status.SETTLED);
        assertThat(run(restarted, new Target("image:S2#1", 1, 1), executed()).status()).isEqualTo(Status.REJECTED);
        attempts.apply(restarted, id);
        assertThat(run(restarted, new Target("image:S2#1", 1, 1), executed()).status()).isEqualTo(Status.SETTLED);
        assertThat(recognized(owner)).isEqualByComparingTo("17");
    }

    @Test
    void aLedgerStateCannotReopenARequestAndInvalidBasisCombinationsAreRefusedByTheDatabase() throws Exception {
        StepOwner owner = owner();
        attempts.execute(owner, call(IMAGE, INPUT), id -> new Observation.Unknown(null, "TIMEOUT"));
        long id = operation(owner, "image:S1#1", 1, 1);
        // settling or storing evidence without a basis
        assertThatThrownBy(() -> jdbc.update("UPDATE provider_operation SET evidence_hash = ?, evidence_json = '{}' "
                + "WHERE id = ?", PROOF, id)).isInstanceOf(DataAccessException.class).hasMessageContaining("basis");
        // even a released reservation and an "applied" ledger state leave the dispatch fence closed
        jdbc.update("UPDATE budget_reservation SET status = 'RELEASED', reserved_remaining_krw = 0, "
                + "closed_at = UTC_TIMESTAMP(6) WHERE id = "
                + "(SELECT reservation_id FROM provider_operation WHERE id = ?)", id);
        assertThat(run(owner, new Target("image:S2#1", 1, 1), executed()).status()).isEqualTo(Status.REJECTED);
        for (String basis : List.of("NEVER_DISPATCHED", "PROVIDER_RESULT", "BILLING_EVENT", "MADE_UP")) {
            assertThatThrownBy(() -> jdbc.update("UPDATE provider_operation SET execution_basis = ?, basis_sha256 = ? "
                    + "WHERE id = ?", basis, PROOF, id)).isInstanceOf(DataAccessException.class);
        }
        assertThatThrownBy(() -> jdbc.update("UPDATE provider_operation SET execution_basis = 'DOCUMENTED_REJECTION' "
                + "WHERE id = ?", id)).isInstanceOf(DataAccessException.class);
        jdbc.update("UPDATE provider_operation SET execution_basis = 'DOCUMENTED_REJECTION', basis_sha256 = ? WHERE id = ?",
                PROOF, id);
        assertThatThrownBy(() -> jdbc.update("UPDATE provider_operation SET basis_sha256 = ? WHERE id = ?", DETAIL, id))
                .isInstanceOf(DataAccessException.class);
        long event = jdbc.queryForObject("SELECT MIN(id) FROM cost_log", Long.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE provider_operation SET evidence_hash = ?, evidence_json = '{}', "
                + "status = 'SETTLED', receipt_outcome = 'RESULT_ADOPTED', receipt_event_id = ?, "
                + "receipt_at = UTC_TIMESTAMP(6) WHERE id = ?", PROOF, event, id)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE production_effect_verdict SET outcome = 'PASS'"
                + " WHERE id = (SELECT MIN(v.id) FROM (SELECT id FROM production_effect_verdict) v)"))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void aStaleVerdictRevisionOrPolicyStopsTheRetryBeforeReservationAndBeforeDispatch() throws Exception {
        StepOwner owner = owner();
        Result done = run(owner, IMAGE, executed());
        attempts.apply(owner, done.operationId());
        attempts.recordVerdict(owner, done.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL);
        Target retry = next(owner, Kind.QUALITY_RETRY, IMAGE);
        attempts.advancePolicy(actor(), "new review policy");
        assertThat(run(owner, retry, executed()).status()).isEqualTo(Status.REJECTED); // before reservation
        assertThat(count("provider_operation", owner)).isEqualTo(1);

        StepOwner second = owner();
        Result secondDone = run(second, IMAGE, executed());
        attempts.apply(second, secondDone.operationId());
        attempts.recordVerdict(second, secondDone.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL);
        Target secondRetry = next(second, Kind.QUALITY_RETRY, IMAGE);
        reserveOnly(second, secondRetry);
        attempts.pointTo(second, "1".repeat(64), "vision-1"); // the revision moved after the reservation
        sends.set(0);
        Result superseded = run(second, secondRetry, executed());
        assertThat(superseded.outcome()).isEqualTo(Outcome.NOT_EXECUTED);
        assertThat(sends).hasValue(0);
        assertThat(reserved(second)).isEqualByComparingTo("0");
        // late evidence of the earlier result is kept but the old revision's verdict is no longer current
        assertThat(attempts.recordVerdict(second, secondDone.operationId(), attempts.policyGeneration(), Review.PASS, DETAIL)).isEqualTo(Review.PASS);
    }

    /** I-RV-01: what a policy change ended is not an ordinary "never ran"; the plain retry of one still works. */
    @Test
    void aRegenerationThatLostItsRejectionIsNeverRetriedAsUnexecuted() throws Exception {
        StepOwner owner = owner();
        Result done = run(owner, IMAGE, executed());
        attempts.apply(owner, done.operationId());
        attempts.recordVerdict(owner, done.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL);
        Target retry = next(owner, Kind.QUALITY_RETRY, IMAGE);
        reserveOnly(owner, retry);
        attempts.advancePolicy(actor(), "the rejecting policy is gone");
        sends.set(0);
        Result superseded = run(owner, retry, executed());
        assertThat(superseded.outcome()).isEqualTo(Outcome.NOT_EXECUTED);
        attempts.apply(owner, superseded.operationId());
        assertThatThrownBy(() -> next(owner, Kind.UNEXECUTED_RETRY, retry)).isInstanceOf(ApiException.class);
        assertThat(run(owner, new Target(IMAGE.key(), 1, 3), executed()).status()).isEqualTo(Status.REJECTED);
        assertThat(sends).hasValue(0);
        assertThat(count("production_effect_authorization", owner)).isEqualTo(1);

        // a retry granted while the rejection still counted loses its permission together with the rejection
        StepOwner other = owner();
        Result first = run(other, IMAGE, executed());
        attempts.apply(other, first.operationId());
        attempts.recordVerdict(other, first.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL);
        Target second = next(other, Kind.QUALITY_RETRY, IMAGE);
        reserveOnly(other, second);
        assertThat(jdbc.update("UPDATE budget_bucket b JOIN budget_policy p ON p.id = b.policy_id JOIN "
                + "production_request r ON r.channel_id = p.channel_id SET b.period_end = b.period_start + INTERVAL 1 SECOND "
                + "WHERE r.id = ? AND p.scope = 'CHANNEL'", other.requestId())).isEqualTo(1); // the budget day ended
        Result ended = run(other, second, executed());
        assertThat(ended.outcome()).isEqualTo(Outcome.NOT_EXECUTED);
        attempts.apply(other, ended.operationId());
        Target third = next(other, Kind.UNEXECUTED_RETRY, second); // the rejection is still current
        attempts.advancePolicy(actor(), "now it is not");
        assertThat(run(other, third, executed()).status()).isEqualTo(Status.REJECTED);
        assertThat(sends).hasValue(1);
    }

    /** I-RV-02: an answer belongs to the policy, revision and reviewer its review was sent under. */
    @Test
    void aReviewCountsOnlyUnderTheConditionsItWasDispatchedWith() throws Exception {
        StepOwner owner = owner();
        Result image = run(owner, IMAGE, executed());
        attempts.apply(owner, image.operationId());
        long policy = attempts.policyGeneration();
        long review = review(owner, "review:image:S1#1.1.1.p" + policy, REVISION, "vision-1", "PASS");
        attempts.advancePolicy(actor(), "changed while the answer was on its way");
        assertThat(attempts.recordVerdict(owner, image.operationId(), review)).isNull();
        assertThat(verdictPolicies(owner)).containsExactly(policy); // kept as evidence of the old policy, only there

        long current = review(owner, "review:image:S1#1.1.1.p" + (policy + 1), REVISION, "vision-1", "REJECT");
        assertThat(attempts.recordVerdict(owner, image.operationId(), current)).isEqualTo(Review.REJECT);
        assertThat(verdictPolicies(owner)).containsExactly(policy, policy + 1);

        long oldReviewer = review(owner, "review:old", REVISION, "vision-0", "PASS");
        assertThat(attempts.recordVerdict(owner, image.operationId(), oldReviewer)).isNull();
        long odd = review(owner, "review:odd", REVISION, "vision-1", "looks fine");
        attempts.pointTo(owner, "1".repeat(64), "vision-1");
        assertThat(attempts.recordVerdict(owner, image.operationId(), odd)).isNull(); // another revision now
        assertThat(verdictPolicies(owner)).hasSize(2);
        assertThatThrownBy(() -> attempts.recordVerdict(owner, image.operationId(), Long.MAX_VALUE))
                .isInstanceOf(ApiException.class);
    }

    private long review(StepOwner owner, String key, String revision, String reviewer, String answer) {
        Result done = execute(owner, new Target(key, 1, 1), EffectAttemptService.reviewInput("8".repeat(64), revision,
                reviewer), new Observation.Executed("prov-" + key.length(), "COMPLETED", answer, "9".repeat(64), TEN, PROOF,
                "review"));
        attempts.apply(owner, done.operationId());
        return done.operationId();
    }

    private List<Long> verdictPolicies(StepOwner owner) {
        return jdbc.queryForList("SELECT v.policy_generation FROM production_effect_verdict v JOIN provider_operation o "
                + "ON o.id = v.operation_id WHERE o.production_request_id = ? ORDER BY v.id", Long.class, owner.requestId());
    }

    @Test
    void policyChangeRacesWithPermitWithoutASendUnderTheOldPolicy() throws Exception {
        for (int i = 0; i < 8; i++) {
            StepOwner owner = owner();
            Result done = run(owner, IMAGE, executed());
            attempts.apply(owner, done.operationId());
            attempts.recordVerdict(owner, done.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL);
            Target retry = next(owner, Kind.QUALITY_RETRY, IMAGE);
            var go = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2)) {
                Future<Result> send = pool.submit(() -> {
                    go.await(5, TimeUnit.SECONDS);
                    return run(owner, retry, executed());
                });
                Future<?> change = pool.submit(() -> {
                    go.await(5, TimeUnit.SECONDS);
                    attempts.advancePolicy(actor(), "race");
                    return null;
                });
                go.countDown();
                change.get(20, TimeUnit.SECONDS);
                Result result = send.get(20, TimeUnit.SECONDS);
                // either the permit came first (settled result) or nothing was sent at all
                boolean sent = result.status() == Status.SETTLED && result.outcome() == Outcome.RESULT_ADOPTED;
                assertThat(sent || result.status() == Status.REJECTED || result.outcome() == Outcome.NOT_EXECUTED).isTrue();
                long dispatched = jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation WHERE "
                        + "production_request_id = ? AND retry_no = 2 AND dispatched_at IS NOT NULL", Long.class,
                        owner.requestId());
                assertThat(dispatched).isEqualTo(sent ? 1 : 0);
            }
        }
    }

    @Test
    void budgetShortageKeepsTheAuthorizationAndProtectsMandatoryReview() throws Exception {
        StepOwner owner = owner(); // request limit 100
        Result done = run(owner, IMAGE, executed());
        attempts.apply(owner, done.operationId());
        attempts.recordVerdict(owner, done.operationId(), attempts.policyGeneration(), Review.REJECT, DETAIL);
        assertThatThrownBy(() -> attempts.authorize(owner, Kind.QUALITY_RETRY, IMAGE, null, null, TEN,
                new BigDecimal("81"))).isInstanceOf(ApiException.class); // 10 + 10 + 81 > 100
        Target retry = attempts.authorize(owner, Kind.QUALITY_RETRY, IMAGE, null, null, TEN, new BigDecimal("80"));
        var tooTight = new Call(retry, INPUT, REVISION, "KRW", TEN, new BigDecimal("81"));
        assertThat(attempts.execute(owner, tooTight, sender(executed())).status()).isEqualTo(Status.REJECTED);
        assertThat(sends).hasValue(1);
        assertThat(count("production_effect_authorization", owner)).isEqualTo(1);
        var fits = new Call(retry, INPUT, REVISION, "KRW", TEN, new BigDecimal("80"));
        assertThat(attempts.execute(owner, fits, sender(executed())).status()).isEqualTo(Status.SETTLED);
        assertThat(sends).hasValue(2);
    }

    @Test
    void aProvenUnexecutedAttemptIsRetriedOnceAndAFailedOneNeedsAUserApproval() throws Exception {
        StepOwner owner = owner();
        reserveOnly(owner, IMAGE);
        attempts.advancePolicy(actor(), "supersede the unsent reservation");
        Result closed = run(owner, IMAGE, executed());
        assertThat(closed.outcome()).isEqualTo(Outcome.NOT_EXECUTED);
        attempts.apply(owner, closed.operationId());
        Target second = next(owner, Kind.UNEXECUTED_RETRY, IMAGE);
        reserveOnly(owner, second);
        attempts.advancePolicy(actor(), "supersede again");
        Result again = run(owner, second, executed());
        attempts.apply(owner, again.operationId());
        assertThatThrownBy(() -> next(owner, Kind.UNEXECUTED_RETRY, second)).isInstanceOf(ApiException.class);
        assertThat(sends).hasValue(0);

        Target clip = new Target("video:S1#1", 1, 1);
        Result failed = run(owner, clip, new Observation.ExecutedFailed("prov-9", "FAILED", null, PROOF, "ran and failed"));
        assertThat(failed.outcome()).isEqualTo(Outcome.EXECUTED_FAILED);
        assertThat(recognized(owner)).isEqualByComparingTo("10"); // proven execution without an amount: the reservation
        attempts.apply(owner, failed.operationId());
        assertThatThrownBy(() -> next(owner, Kind.QUALITY_RETRY, clip)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> next(owner, Kind.UNEXECUTED_RETRY, clip)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> next(owner, Kind.RECOVERY_RETRY, clip)).isInstanceOf(ApiException.class); // no approval
        assertThat(attempts.authorize(owner, Kind.RECOVERY_RETRY, clip, "approval-7", null, TEN, BigDecimal.ZERO))
                .isEqualTo(new Target("video:S1#1", 1, 2));
    }

    @Test
    void theEarlierEntryPointsAndPipelinesStaySeparate() throws Exception {
        StepOwner owner = owner();
        assertThatThrownBy(() -> costs.executeEffect(owner, EffectKey.forInput(owner.requestId(), ProductionStage.IMAGE,
                "video", 1), INPUT, new PricedRequest("KRW", TEN, "SUCCESS"))).isInstanceOf(ApiException.class);
        assertThat(count("provider_operation", owner)).isZero();
        jdbc.update("UPDATE production_request SET pipeline_version = 'v2-fixed-1' WHERE id = ?", owner.requestId());
        assertThatThrownBy(() -> run(owner, IMAGE, executed())).isInstanceOf(ApiException.class);
        assertThat(costs.executeEffect(owner, EffectKey.forInput(owner.requestId(), ProductionStage.IMAGE, "video", 1),
                INPUT, new PricedRequest("KRW", TEN, "SUCCESS")).receipt().outcome()).isEqualTo(Outcome.RESULT_ADOPTED);
        assertThat(EffectKey.forAttempt(1, ProductionStage.IMAGE, "image:S1", 1, 1))
                .isEqualTo(EffectKey.forInput(1, ProductionStage.IMAGE, "image:S1", 1));
        assertThat(EffectKey.forAttempt(1, ProductionStage.IMAGE, "image:S1", 1, 2))
                .isNotEqualTo(EffectKey.forAttempt(1, ProductionStage.IMAGE, "image:S1", 2, 1));
    }

    @Test
    void noEffectAfterScriptIsReservedWithoutAnApprovedScript() throws Exception {
        StepOwner owner = owner();
        jdbc.update("DELETE FROM production_script_approval WHERE production_request_id = ?", owner.requestId());
        assertThat(run(owner, IMAGE, executed()).status()).isEqualTo(Status.REJECTED);
        assertThat(sends).hasValue(0);
        assertThat(count("provider_operation", owner)).isZero();
    }

    // ---------------------------------------------------------------- helpers
    private void approveScript(long id) {
        jdbc.update("INSERT INTO production_script_revision (production_request_id, production_step_id, revision_no, "
                + "body_json, body_sha256, evidence_sha256, state, exchange_ref, reviewer, policy_version) SELECT "
                + "production_request_id, id, 1, '{}', SHA2('{}', 256), SHA2('{}', 256), 'APPROVED', 'e1', 'r', 'p' "
                + "FROM production_step WHERE production_request_id = ? "
                + "AND stage = 'SCRIPT'", id);
        jdbc.update("INSERT INTO production_script_verdict (script_revision_id, policy_version, reviewer, decision, score, "
                + "payload_json, payload_sha256) SELECT id, 'p', 'r', 'APPROVED', 95, '{}', SHA2('{}', 256) "
                + "FROM production_script_revision WHERE production_request_id = ?", id);
        jdbc.update("INSERT INTO production_script_approval (production_request_id, script_revision_id, verdict_id, "
                + "body_sha256) SELECT r.production_request_id, r.id, v.id, r.body_sha256 FROM production_script_revision r "
                + "JOIN production_script_verdict v ON v.script_revision_id = r.id WHERE r.production_request_id = ?", id);
    }

    private Observation executed() {
        return new Observation.Executed("prov-ok", "COMPLETED", "ref", "8".repeat(64), TEN, PROOF, "result verified");
    }

    private EffectAttemptService.Sender sender(Observation observation) {
        return id -> {
            sends.incrementAndGet();
            return observation;
        };
    }

    private Call call(Target target, String input) {
        return new Call(target, input, REVISION, "KRW", TEN, BigDecimal.ZERO);
    }

    private Result run(StepOwner owner, Target target, Observation observation) {
        return execute(owner, target, INPUT, observation);
    }

    private Result execute(StepOwner owner, Target target, String input, Observation observation) {
        return attempts.execute(owner, call(target, input), sender(observation));
    }

    private Target next(StepOwner owner, Kind kind, Target from) {
        return attempts.authorize(owner, kind, from, null, null, TEN, BigDecimal.ZERO);
    }

    /** A crash between the reservation and the permit: the lease check of the dispatch fails after the reservation. */
    private void reserveOnly(StepOwner owner, Target target) {
        jdbc.update("UPDATE production_step SET status = 'RUNNING' WHERE id = ?", owner.stepId());
        control.setSpending(true, "reserve", control.get().version(), actor());
        var blocked = new AtomicInteger();
        jdbc.execute("CREATE OR REPLACE TRIGGER trg_test_no_dispatch BEFORE UPDATE ON provider_operation FOR EACH ROW "
                + "FOLLOWS trg_provider_operation_immutable BEGIN IF NEW.status = 'DISPATCHED' THEN "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'test crash before permit'; END IF; END");
        try {
            run(owner, target, executed());
        } catch (DataAccessException expected) {
            blocked.incrementAndGet();
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_no_dispatch");
        }
        assertThat(blocked).hasValue(1);
        assertThat(jdbc.queryForObject("SELECT status FROM provider_operation WHERE id = ?", String.class,
                operation(owner, target.key(), target.generation(), target.retry()))).isEqualTo("RESERVED");
    }

    private List<Object> race(int threads, Callable<?> work) throws Exception {
        var go = new CountDownLatch(1);
        List<Object> results = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    go.await(5, TimeUnit.SECONDS);
                    return work.call();
                }));
            }
            go.countDown();
            for (Future<?> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
        }
        return results;
    }

    private long operation(StepOwner owner, String target, int generation, int retry) {
        return jdbc.queryForObject("SELECT id FROM provider_operation WHERE production_request_id = ? AND "
                + "logical_target = ? AND input_generation = ? AND retry_no = ?", Long.class, owner.requestId(), target,
                generation, retry);
    }

    private long count(String table, StepOwner owner) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE production_request_id = ?", Long.class,
                owner.requestId());
    }

    private BigDecimal recognized(StepOwner owner) {
        return sum(owner, "recognized_cost_krw");
    }

    private BigDecimal reserved(StepOwner owner) {
        return sum(owner, "reserved_remaining_krw");
    }

    private BigDecimal sum(StepOwner owner, String column) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(r." + column + "), 0) FROM provider_operation o "
                + "JOIN budget_reservation r ON r.id = o.reservation_id WHERE o.production_request_id = ?",
                BigDecimal.class, owner.requestId());
    }

    private Actor actor() {
        try {
            return Actor.admin(ApiTestSupport.admin(accounts, jdbc).id());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private StepOwner owner() throws Exception {
        var admin = ApiTestSupport.admin(accounts, jdbc);
        Actor actor = Actor.admin(admin.id());
        long channel = channels.create(ApiTestSupport.uniqueKey("attempt-channel"), "en", "UTC", null, actor).channel().id();
        policies.create("CONTENT_TYPE", channel, "SHORTS", "LIFETIME", new BigDecimal("100"), "UTC", null, actor);
        policies.create("CHANNEL", channel, null, "DAY", new BigDecimal("500"), "UTC", null, actor);
        String key = ApiTestSupport.uniqueKey("attempt-request");
        mvc.perform(post("/api/v1/production-requests").with(ApiTestSupport.as(admin))
                        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channelId\":\"" + channel + "\",\"contentType\":\"SHORTS\"}"))
                .andExpect(status().isCreated());
        long id = jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = ?", Long.class, key);
        jdbc.update("DELETE FROM production_discovery WHERE production_request_id = ?", id);
        jdbc.update("UPDATE production_request SET pipeline_version = 'v2-media-3', status = 'RUNNING', "
                + "lease_owner = 'test-worker', lease_epoch = 1, lease_until = UTC_TIMESTAMP(6) + INTERVAL 5 MINUTE "
                + "WHERE id = ?", id);
        long step = jdbc.queryForObject("SELECT id FROM production_step WHERE production_request_id = ? AND stage = 'IMAGE'",
                Long.class, id);
        jdbc.update("UPDATE production_step SET status = 'RUNNING' WHERE id = ?", step);
        var owner = new StepOwner(id, step, "test-worker", 1);
        approveScript(id);
        attempts.pointTo(owner, REVISION, "vision-1");
        return owner;
    }
}
