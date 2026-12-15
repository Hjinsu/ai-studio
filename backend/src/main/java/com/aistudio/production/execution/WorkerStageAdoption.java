package com.aistudio.production.execution;

import java.util.HashMap;
import java.util.Objects;
import java.util.function.Predicate;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aistudio.production.content.ExpertPrompts;
import com.aistudio.production.contract.DiscoveryEvaluator;
import com.aistudio.production.contract.DiscoveryExecutionPort;
import com.aistudio.production.contract.PlanningExecutionPort;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionDiscovery.Response;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionPlanning.Research;
import com.aistudio.production.contract.ProductionPlanning.Scenes;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.StepStatus;
import com.aistudio.production.contract.WorkerDiscoveryRequest;
import com.aistudio.production.contract.WorkerExchange;
import com.aistudio.production.discovery.DiscoveryInputs;
import com.aistudio.production.discovery.DiscoverySelections;
import com.aistudio.production.discovery.DiscoveryResponseValidator;
import com.aistudio.production.stage.PlanningReview;
import com.aistudio.production.worker.WorkerOutputContract;

import tools.jackson.databind.json.JsonMapper;

/** Common worker adoption. No CLI, filesystem or network activity occurs in the transaction. */
@Service
public class WorkerStageAdoption {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(WorkerStageAdoption.class);

    private final ManualWorkerExchange exchanges;
    private final ExecutionMapper requests;
    private final DiscoveryExecutionPort discovery;
    private final DiscoveryEvaluator evaluator;
    private final PlanningExecutionPort planning;
    private final ObjectProvider<PlanningReview> review;
    private final JsonMapper json;
    private final com.aistudio.production.script.ScriptApprovalService scripts;
    private final ProductionHoldMapper holds;
    private final com.aistudio.production.media.storage.MediaProfileMapper profiles;
    private final WorkerExchangeMapper jobs;
    private final com.aistudio.production.media.product.RealMediaWork media;
    private final java.time.Clock clock;
    private final com.aistudio.production.planning.PlanningResultMapper results;

    WorkerStageAdoption(ManualWorkerExchange exchanges, ExecutionMapper requests,
            DiscoveryExecutionPort discovery, DiscoveryEvaluator evaluator, PlanningExecutionPort planning,
            ObjectProvider<PlanningReview> review, JsonMapper json,
            com.aistudio.production.script.ScriptApprovalService scripts, ProductionHoldMapper holds,
            WorkerExchangeMapper jobs, com.aistudio.production.planning.PlanningResultMapper results,
            com.aistudio.production.media.storage.MediaProfileMapper profiles,
            com.aistudio.production.media.product.RealMediaWork media, java.time.Clock clock) {
        this.media = media;
        this.clock = clock;
        this.profiles = profiles;
        this.scripts = scripts;
        this.holds = holds;
        this.jobs = jobs;
        this.results = results;
        this.exchanges = exchanges;
        this.requests = requests;
        this.discovery = discovery;
        this.evaluator = evaluator;
        this.planning = planning;
        this.review = review;
        this.json = json;
    }

    @Transactional
    public boolean adopt(StepOwner owner, String fixedInput, WorkerExchange.Draft draft, WorkerExchange.Review review) {
        return adopt(owner, fixedInput, draft, review, () -> {}, () -> {});
    }

    @Transactional
    public boolean adopt(StepOwner owner, String fixedInput, WorkerExchange.Draft draft, WorkerExchange.Review review,
            Runnable guard, Runnable onAdopted) {
        guard.run();
        var identity = review.identity();
        if (!PlanningJson.matches(fixedInput, identity.inputSha256())) {
            throw new IllegalArgumentException("Worker input does not match the issued input");
        }
        return exchanges.adopt(owner, identity.stage(), draft, review, body -> {
            boolean attempts = requests.lock(owner.requestId()).attempts();
            if (attempts && identity.stage() == ProductionStage.SCRIPT) {
                reviewScript(owner, identity, fixedInput, draft.payload(), body);
                onAdopted.run();
                return;
            }
            // Names the first path that breaks the stage contract; the canonical checks below stay unchanged.
            if (!(attempts && identity.stage() == ProductionStage.SCENES)) {
                WorkerOutputContract.requireCanonical(identity.stage(), body);
            }
            boolean eligible = identity.stage() == ProductionStage.DISCOVER
                    ? adoptDiscovery(owner, identity.jobId(), fixedInput, body, review.payloadSha256())
                    : adoptPlanning(owner, identity, fixedInput, body, attempts);
            int changed = eligible ? requests.succeedStep(owner.requestId(), owner.stepId(), "worker:" + identity.jobId())
                    : requests.endStep(owner.requestId(), owner.stepId(), StepStatus.FAILED, "DISCOVERY_NO_ELIGIBLE");
            if (changed != 1) {
                throw new IllegalStateException("Worker stage could not finish");
            }
            onAdopted.run();
        });
    }

    public record ScenesCandidate(long exchange, String draftHash, String reviewHash, String body) {}

    @FunctionalInterface
    public interface ScenesSelection {
        ScenesCandidate choose(WorkerExchange.Review reviewed, Predicate<ScenesCandidate> eligible);
    }

    private static final class ScenesBudgetIneligible extends IllegalArgumentException {
        private ScenesBudgetIneligible(String reason) {
            super(reason);
        }
    }

    /** Selects a validated candidate under the active lease, including when the current result is unusable. */
    @Transactional
    public boolean selectScenes(StepOwner owner, String fixedInput, WorkerExchange.Identity current,
            WorkerExchange.Draft draft, WorkerExchange.Review reviewed, Runnable guard,
            ScenesSelection selection, Runnable onAdopted) {
        guard.run();
        exchanges.verifyCurrentScenes(owner, current);
        if (!PlanningJson.matches(fixedInput, current.inputSha256()) || !requests.lock(owner.requestId()).attempts()) {
            throw new IllegalArgumentException("Invalid current scenes input");
        }
        var validated = new HashMap<ScenesCandidate, ProductionPlanning.Validation>();
        if (reviewed != null) {
            WorkerExchange.verifyLineage(current, draft, reviewed);
            var candidate = new ScenesCandidate(current.jobId(), reviewed.draftSha256(), reviewed.payloadSha256(),
                    reviewed.payload());
            validated.put(candidate, validatePlanning(owner, ProductionStage.SCENES, fixedInput, candidate.body(), true));
        }
        var selected = selection.choose(reviewed, candidate -> {
            if (!PlanningJson.matches(candidate.body(), candidate.reviewHash())) {
                throw new IllegalArgumentException("Scenes candidate hash mismatch");
            }
            try {
                validated.computeIfAbsent(candidate,
                        result -> validatePlanning(owner, ProductionStage.SCENES, fixedInput, result.body(), true));
                return true;
            } catch (ScenesBudgetIneligible ineligible) {
                return false;
            }
        });
        if (selected == null) {
            return false;
        }
        var validation = Objects.requireNonNull(validated.get(selected), "SCENES candidate must be validated before selection");
        exchanges.selectScenes(owner, current, selected.exchange(), selected.draftHash(), selected.reviewHash());
        planning.applyWorker(owner, selected.exchange(), ProductionStage.SCENES, fixedInput, selected.body(), validation);
        if (requests.succeedStep(owner.requestId(), owner.stepId(), "worker:" + selected.exchange()) != 1) {
            throw new IllegalStateException("Scenes selection could not finish");
        }
        onAdopted.run();
        return true;
    }

    private boolean adoptDiscovery(StepOwner owner, long jobId, String fixedInput, String body, String hash) {
        var input = readCanonical(fixedInput, WorkerDiscoveryRequest.class);
        if (!Objects.equals(input.discovery(), discovery.input(owner.requestId()))) {
            throw new IllegalArgumentException("Worker discovery input does not match the request");
        }
        DiscoveryInputs.validate(input.discovery());
        var response = readCanonical(body, Response.class);
        DiscoveryResponseValidator.validate(input.discovery(), response);
        var candidates = expertReviewed(owner.requestId()) ? DiscoverySelections.expertScores(response)
                : evaluator.evaluate(input.discovery(), response,
                        discovery.catalog(owner.requestId(), response.candidates()));
        discovery.applyWorker(owner, jobId, body, hash, candidates);
        boolean manual = discovery.manualMode(owner.requestId());
        return candidates.stream().anyMatch(candidate -> manual ? candidate.manuallySelectable() : candidate.eligible());
    }

    private boolean adoptPlanning(StepOwner owner, WorkerExchange.Identity identity, String fixedInput, String body,
            boolean attempts) {
        var validation = validatePlanning(owner, identity.stage(), fixedInput, body, attempts);
        planning.applyWorker(owner, identity.jobId(), identity.stage(), fixedInput, body, validation);
        return true;
    }

    private ProductionPlanning.Validation validatePlanning(StepOwner owner, ProductionStage stage,
            String fixedInput, String body, boolean attempts) {
        if (stage == ProductionStage.SCENES && attempts) {
            WorkerOutputContract.requireSpecScenes(body);
        }
        Object input = switch (stage) {
            case RESEARCH -> planning.researchInput(owner.requestId());
            case SCRIPT -> planning.scriptInput(owner.requestId());
            case SCENES -> planning.scenesInput(owner.requestId());
            default -> throw new IllegalArgumentException("Invalid Worker planning stage");
        };
        if (!PlanningJson.encode(input).json().equals(fixedInput)) {
            throw new IllegalArgumentException("Worker planning input no longer matches the selected revision");
        }
        Object result = switch (stage) {
            case RESEARCH -> readCanonical(body, Research.class);
            case SCRIPT -> readCanonical(body, Script.class);
            case SCENES -> attempts ? specScenes(owner.requestId(), (com.aistudio.production.contract.ProductionPlanning.ScenesInput) input, body)
                    : workerScenes(body);
            default -> throw new IllegalArgumentException("Invalid Worker planning stage");
        };
        var validation = review.getObject().review(stage, input, result, expertReviewed(owner.requestId()));
        if (validation.blocked()) {
            // The blocking finding codes tell the user what to fix; locations and corrections stay in the review.
            throw new IllegalArgumentException(ProductionPlanning.BLOCKED + " " + validation.findings().stream()
                    .filter(f -> f.severity() == ProductionPlanning.Severity.BLOCK).map(ProductionPlanning.Finding::code)
                    .distinct().sorted().toList());
        }
        return validation;
    }

    /** The scenes of scenes-plan-2; its specification is checked against the approved script and the frozen references. */
    private Scenes specScenes(long requestId, ProductionPlanning.ScenesInput input, String body) {
        var value = readCanonical(body, ProductionPlanning.SpecScenes.class);
        scripts.requireApproved(requestId, input.scriptRef().bodyHash());
        if (value.spec() == null) {
            throw new IllegalArgumentException("Worker scenes require a production specification");
        }
        var profile = scenesProfile(requestId);
        if (value.spec().shots().stream().anyMatch(s -> (s.action() == null) != (profile.animation() == null))) {
            throw new IllegalArgumentException("Shot contract differs from the frozen production mode");
        }
        if (profile.animation() != null && value.spec().shots().stream().flatMap(s -> s.characters().stream())
                .anyMatch(c -> !profile.animation().matches(c.characterId(), c.version()))) {
            throw new IllegalArgumentException("The shot character differs from the frozen version");
        }
        var references = profile.references() == null ? java.util.List.<com.aistudio.production.contract.ProductionSpec.Reference>of()
                : profile.references();
        var decision = value.spec().review(input.script(), input.scriptRef().bodyHash(), references,
                expertReviewed(requestId));
        if (decision.decision() == com.aistudio.production.contract.ProductionSpec.Decision.BLOCK) {
            throw new IllegalArgumentException(ProductionPlanning.BLOCKED + " " + decision.findings().stream()
                    .map(com.aistudio.production.contract.ProductionSpec.Finding::code).distinct().sorted().toList());
        }
        if (!value.spec().scenes().stream().map(com.aistudio.production.contract.ProductionSpec.Scene::id).toList()
                .equals(value.scenes().stream().map(ProductionPlanning.Scene::id).toList())) {
            throw new IllegalArgumentException("The specification must follow the reviewed scenes");
        }
        if (profile.supplierMode() == com.aistudio.production.contract.RealMediaProfile.SupplierMode.REAL
                && profile.prompts() != null && profile.prompts().planningAvailableKrw() != null) {
            var available = new java.math.BigDecimal(profile.prompts().planningAvailableKrw());
            var minimum = media.minimumAttemptKrw(profile, input.script(), value.spec(), clock.instant())
                    .orElseThrow(() -> new ScenesBudgetIneligible("MEDIA_BUDGET_ESTIMATE_UNAVAILABLE"));
            if (minimum.compareTo(available) > 0) {
                log.info("SCENES of request {} needs at least {} KRW with {} KRW available at planning",
                        requestId, minimum.toPlainString(), available.toPlainString());
                throw new ScenesBudgetIneligible("MEDIA_BUDGET_EXCEEDED");
            }
        }
        return aligned(new Scenes(value.visualStyle(), value.scenes(), value.dynamicPlan()));
    }

    private com.aistudio.production.contract.RealMediaProfile scenesProfile(long requestId) {
        var profile = profiles.find(requestId);
        if (profile == null || !PlanningJson.matches(profile.json(), profile.hash())) {
            throw new IllegalStateException("The request profile is unavailable");
        }
        return json.readValue(profile.json(), com.aistudio.production.contract.RealMediaProfile.class);
    }

    /** SCRIPT of v2-media-3: the draft is the script, the review is its verdict; the server decides (ADR-094). */
    private void reviewScript(StepOwner owner, WorkerExchange.Identity identity, String fixedInput, String draft,
            String body) {
        WorkerOutputContract.requireCanonical(ProductionStage.SCRIPT, draft);
        Script script = readCanonical(draft, Script.class);
        var verdict = readCanonical(body, com.aistudio.production.script.ScriptVerdict.class);
        var input = planning.scriptInput(owner.requestId());
        if (!PlanningJson.encode(input).json().equals(fixedInput)) {
            throw new IllegalArgumentException("Worker planning input no longer matches the selected revision");
        }
        String hash = PlanningJson.encode(script).hash();
        if (!hash.equals(verdict.reviewedScriptHash()) || !input.researchRef().bodyHash().equals(verdict.evidenceHash())) {
            throw new IllegalArgumentException("The verdict reviews a different script or evidence");
        }
        var validation = scriptValidation(owner.requestId(), input, script);
        var decision = scripts.decide(owner, script, input.researchRef().bodyHash(),
                issued(identity), verdict, !validation.blocked(), identity.attempt() < ExecutionProperties.MAX_ATTEMPTS);
        if (com.aistudio.production.script.ScriptVerdict.POLICY_3.equals(verdict.policyVersion())
                && (decision == com.aistudio.production.script.ScriptVerdict.Decision.HOLD_HUMAN
                    || decision == com.aistudio.production.script.ScriptVerdict.Decision.BLOCKED)) {
            var selected = scripts.selectV8Fallback(owner, input.researchRef().bodyHash(),
                    candidate -> !scriptValidation(owner.requestId(), input, candidate).blocked());
            if (selected != null) {
                var selectedScript = readCanonical(selected.scriptJson(), Script.class);
                planning.applyWorker(owner, selected.exchangeId(), ProductionStage.SCRIPT, fixedInput, selected.scriptJson(),
                        scriptValidation(owner.requestId(), input, selectedScript));
                if (requests.succeedStep(owner.requestId(), owner.stepId(), "worker:" + selected.exchangeId()) != 1) {
                    throw new IllegalStateException("Selected script could not finish");
                }
                return;
            }
            decision = com.aistudio.production.script.ScriptVerdict.Decision.BLOCKED;
        }
        int changed = switch (decision) {
            case APPROVED -> {
                planning.applyWorker(owner, identity.jobId(), ProductionStage.SCRIPT, fixedInput, draft, validation);
                yield requests.succeedStep(owner.requestId(), owner.stepId(), "worker:" + identity.jobId());
            }
            case BLOCKED -> requests.endStep(owner.requestId(), owner.stepId(), StepStatus.FAILED, "SCRIPT_BLOCKED");
            case HOLD_HUMAN -> {
                int held = requests.holdMedia(owner.requestId(), owner.stepId(), ProductionHolds.SCRIPT);
                ProductionHolds.record(holds, owner.requestId(), owner.stepId(), ProductionHolds.SCRIPT, "script:" + hash);
                yield held;
            }
            case REVISION_REQUIRED -> 1; // the step stays open for the next Worker attempt
            case NOT_APPLIED -> throw new IllegalArgumentException("The verdict is for an earlier script");
        };
        if (changed != 1) {
            throw new IllegalStateException("Worker stage could not finish");
        }
    }

    /**
     * A SCRIPT step with no attempt left whose latest revision still waits for a rewrite: the revision and the step are
     * held for a person, as a review on the last attempt would have held them (2026-12-10). The request lock is held.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public boolean holdUnrewritableScript(long requestId, long stepId) {
        String hash = scripts.holdUnrewritable(requestId);
        if (hash == null) {
            return false;
        }
        if (requests.holdMedia(requestId, stepId, ProductionHolds.SCRIPT) != 1) {
            throw new IllegalStateException("Worker stage could not be held");
        }
        ProductionHolds.record(holds, requestId, stepId, ProductionHolds.SCRIPT, "script:" + hash);
        return true;
    }

    private ProductionPlanning.Validation scriptValidation(long requestId, ProductionPlanning.ScriptInput input,
            Script script) {
        boolean animation = scenesProfile(requestId).animation() != null;
        if (animation != "action-1".equals(script.timingRuleVersion())) {
            throw new IllegalArgumentException("Script timing differs from the frozen mode");
        }
        var expert = expertProfile(requestId);
        if (animation || expert != null && ExpertPrompts.expertReviewed(expert.version())) {
            return new com.aistudio.production.stage.ScriptReview().reviewStructure(input, script);
        }
        if (expert != null && ExpertPrompts.untimedV8(expert.version())) {
            return new com.aistudio.production.stage.ScriptReview().reviewUntimed(input, script);
        }
        return variableLength(review.getObject().review(ProductionStage.SCRIPT, input, script), script,
                com.aistudio.production.script.ScriptVerdict.usesRequiredFixes(verdictPolicy(requestId)));
    }

    /**
     * U17: the new pipeline has no minimum or target length and stops at 180 seconds; every other script rule is
     * unchanged. The maximum applies to the larger of the declared length and the server estimate (2026-12-10), as
     * the declared length may differ from the estimate by up to {@code ScriptReview.ESTIMATE_TOLERANCE}.
     */
    static ProductionPlanning.Validation variableLength(ProductionPlanning.Validation server, Script script,
            boolean checkServerEstimate) {
        var findings = new java.util.ArrayList<>(server.findings());
        findings.removeIf(f -> f.code().equals("DURATION_UNSUITABLE") || f.code().equals("DURATION_ADJUSTMENT"));
        int estimate = checkServerEstimate ? com.aistudio.production.stage.SpeechTiming.estimateMs(script.segments())
                : script.estimatedDurationMs();
        if (Math.max(script.estimatedDurationMs(), estimate) > MAX_SCRIPT_MS) {
            findings.add(new ProductionPlanning.Finding(ProductionPlanning.Severity.BLOCK, "DURATION_UNSUITABLE",
                    "script.estimatedDurationMs", java.util.List.of(Integer.toString(estimate)),
                    "Estimated speech must not exceed 180 seconds."));
        }
        return new ProductionPlanning.Validation(findings);
    }

    /** The longest script the new pipeline takes; the rendered narration is capped at the same length. */
    private static final int MAX_SCRIPT_MS = 180_000;

    /** Stores the script a person approved; returns the step result reference. The request lock is held. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public String adoptApprovedScript(long requestId, long stepId, String scriptHash) {
        var latest = scripts.latest(requestId);
        var job = latest == null || !latest.exchange().startsWith("worker:") ? null : jobs.applied(requestId, stepId,
                Long.parseLong(latest.exchange().substring("worker:".length())), scriptHash);
        if (job == null || !latest.scriptHash().equals(scriptHash)) {
            throw new IllegalStateException("The approved script has no Worker exchange");
        }
        var input = json.readValue(job.inputJson(), ProductionPlanning.ScriptInput.class);
        var validation = scriptValidation(requestId, input, json.readValue(latest.scriptJson(), Script.class));
        if (validation.blocked()) {
            throw new com.aistudio.shared.api.ApiException(com.aistudio.shared.api.ErrorCode.POLICY_VIOLATION,
                    "The script fails a required server check.");
        }
        if (results.adoptWorker(job.id(), requestId, stepId, ProductionPlanning.VERSION, job.inputSha256(),
                job.inputJson(), scriptHash, latest.scriptJson(),
                com.aistudio.production.planning.PlanningValidationRecord.encode(validation)) != 1) {
            throw new IllegalStateException("The approved script could not be stored");
        }
        return "worker:" + job.id();
    }

    /** What the next rewrite must answer: the rejected script with its verdict and the server findings, as data. */
    @Transactional(readOnly = true)
    public String revision(StepOwner owner, ProductionStage stage) {
        var latest = stage == ProductionStage.SCRIPT ? scripts.latest(owner.requestId()) : null;
        if (latest == null || !"REVISION_REQUIRED".equals(latest.state())) {
            return null;
        }
        var script = json.readValue(latest.scriptJson(), Script.class);
        return json.writeValueAsString(java.util.Map.of("previousScript", json.readTree(latest.scriptJson()),
                "verdict", json.readTree(latest.verdictJson()), "serverFindings",
                scriptValidation(owner.requestId(), planning.scriptInput(owner.requestId()), script).findings()));
    }

    /** State of a v2-media-3 script that was reviewed but did not finish its step, or null. */
    @Transactional(readOnly = true)
    public String unfinishedScript(StepOwner owner, ProductionStage stage) {
        var latest = stage == ProductionStage.SCRIPT ? scripts.latest(owner.requestId()) : null;
        return latest == null || "APPROVED".equals(latest.state()) ? null : latest.state();
    }

    @Transactional
    public boolean recordLate(StepOwner owner, WorkerExchange.Draft draft, WorkerExchange.Review review) {
        return exchanges.recordLate(owner, draft, review, body -> {
            if (review.identity().stage() == ProductionStage.SCRIPT && requests.lock(owner.requestId()).attempts()) {
                scripts.recordLate(owner,
                        issued(review.identity()),
                        readCanonical(body, com.aistudio.production.script.ScriptVerdict.class));
            }
        });
    }

    /**
     * The review this exchange was issued to, named by the AI that actually ran its review slot (V28), under the
     * verdict policy the request's frozen prompts name.
     */
    private com.aistudio.production.script.ScriptVerdict.Issued issued(WorkerExchange.Identity identity) {
        return com.aistudio.production.script.ScriptVerdict.Issued.worker(identity.jobId(),
                jobs.reviewer(identity.jobId(), identity.attempt(), identity.epoch()), verdictPolicy(identity.requestId()));
    }

    /** {@code script-verdict-2} for requests frozen with {@code ifnova-expert-prompts-6}; every other one keeps version 1. */
    private com.aistudio.production.content.ExpertPrompts.Selection expertProfile(long requestId) {
        var profile = profiles.find(requestId);
        return profile == null ? null
                : com.aistudio.production.content.ExpertPrompts.fromProfile(profile.json(), profile.hash(), json);
    }

    private boolean expertReviewed(long requestId) {
        var expert = expertProfile(requestId);
        return expert != null && ExpertPrompts.expertReviewed(expert.version());
    }

    String verdictPolicy(long requestId) {
        var expert = expertProfile(requestId);
        if (expert != null && com.aistudio.production.content.ExpertPrompts.v8(expert.version())) {
            return com.aistudio.production.script.ScriptVerdict.POLICY_3;
        }
        return expert != null && com.aistudio.production.content.ExpertPrompts.aligned(expert.version())
                ? com.aistudio.production.script.ScriptVerdict.POLICY_2
                : com.aistudio.production.script.ScriptVerdict.POLICY;
    }

    /**
     * The required server checks a held script fails, as their corrections; empty when a person may approve it. Only
     * creative quality can be decided by a person: these checks hold for every approval.
     */
    @Transactional(readOnly = true)
    public java.util.List<String> heldScriptFailures(long requestId, long stepId, String scriptHash) {
        var latest = scripts.latest(requestId);
        var job = latest == null || !latest.exchange().startsWith("worker:") ? null : jobs.applied(requestId, stepId,
                Long.parseLong(latest.exchange().substring("worker:".length())), scriptHash);
        if (job == null || !latest.scriptHash().equals(scriptHash)) {
            return java.util.List.of("The held script has no Worker exchange.");
        }
        var input = json.readValue(job.inputJson(), ProductionPlanning.ScriptInput.class);
        var failures = new java.util.ArrayList<>(scripts.heldReviewFailures(requestId));
        scriptValidation(requestId, input, json.readValue(latest.scriptJson(), Script.class)).findings().stream()
                .filter(f -> f.severity() == ProductionPlanning.Severity.BLOCK)
                .map(f -> f.code() + ": " + f.correction()).forEach(failures::add);
        return java.util.List.copyOf(failures);
    }

    private Scenes workerScenes(String body) {
        return aligned(readCanonical(body, Scenes.class));
    }

    private static Scenes aligned(Scenes result) {
        if (result.dynamicPlan() == null || result.scenes() == null
                || result.dynamicPlan().scenes().size() != result.scenes().size()) {
            throw new IllegalArgumentException("Worker scenes require an aligned dynamic plan");
        }
        for (int i = 0; i < result.scenes().size(); i++) {
            var scene = result.scenes().get(i);
            var intent = result.dynamicPlan().scenes().get(i);
            if (!intent.id().equals(scene.id()) || !intent.segmentIds().equals(scene.segmentIds())) {
                throw new IllegalArgumentException("Dynamic plan must follow the reviewed scene range");
            }
        }
        return result;
    }

    private <T> T readCanonical(String body, Class<T> type) {
        T value = json.readValue(body, type);
        if (!PlanningJson.encode(value).json().equals(body)) {
            throw new IllegalArgumentException("Worker payload must match its canonical stage schema");
        }
        return value;
    }
}
