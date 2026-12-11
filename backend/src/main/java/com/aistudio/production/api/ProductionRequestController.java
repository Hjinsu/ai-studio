package com.aistudio.production.api;

import java.net.URI;
import java.time.Instant;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.aistudio.content.command.IdempotentCommands;
import com.aistudio.production.contract.ProductionDiscovery.EvaluatedCandidate;
import com.aistudio.production.contract.ProductionDiscovery.Mode;
import com.aistudio.production.contract.ProductionStatus;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.media.product.MediaCueReviews;
import com.aistudio.production.media.product.MediaMotionReviews;
import com.aistudio.security.CurrentActor;
import com.aistudio.shared.api.ApiId;
import com.aistudio.shared.api.PageResponse;
import com.aistudio.shared.api.PageResponse.PageQuery;

@RestController
@RequestMapping("/api/v1/production-requests")
class ProductionRequestController {
    record Create(@NotNull @Pattern(regexp = ApiId.PATTERN) String channelId,
            @NotNull @Pattern(regexp = "SHORTS|LONGFORM") String contentType,
            Mode selectionMode, @Min(5) @Max(10) Integer candidateCount, Boolean mediaEnabled,
            @Pattern(regexp = "v2-media-[23]") String pipelineVersion) {}

    record Choose(@NotNull @Min(1) @Max(10) Integer candidateId, @NotNull @Min(0) Integer version,
            @NotNull @Pattern(regexp = "[0-9a-f]{64}") String batchToken, Boolean confirmReview) {}

    record Discovery(Mode selectionMode, int candidateCount, int version, String batchToken, boolean awaitingSelection,
            List<EvaluatedCandidate> candidates, Integer chosenCandidateId, Integer selectedCandidateId,
            String selectionReason) {}

    record Summary(String id, ProductionStatus status) {}

    record ListItem(String id, String channelId, String channelName, String selectedTitle, ProductionStatus status,
            String limitKrw, String reservedKrw, String recognizedKrw, Instant createdAt) {}

    record Detail(String id, String channelId, String contentType, ProductionStatus status,
            String contentId, String runId, Instant cancelRequestedAt, String limitKrw, String reservedKrw,
            String recognizedKrw, List<ProductionRequestMapper.Step> steps, WorkerStatus worker) {}

    enum WorkerReason { WAITING_FOR_USER, WAITING_FOR_SELECTION, LEASE_ACTIVE, RETRY_WAIT, ATTEMPTS_EXHAUSTED,
        INSTRUCTIONS_UNAVAILABLE, WAITING_FOR_REVIEW, EVIDENCE_COLLECTING, EVIDENCE_UNAVAILABLE }

    record WorkerStatus(ProductionStage stage, WorkerReason reason) {}

    record PlanningResult(String operationId, String workerExchangeId, ProductionStage stage,
            String bodyHash, Object body, com.aistudio.production.contract.ProductionPlanning.Validation validation) {}

    record PlannedShot(String id, String sceneId, List<String> segmentIds, String imagePrompt, String videoPrompt,
            List<String> mustNot, List<com.aistudio.production.contract.ProductionSpec.Character> characters) {}

    record Planning(String executionMode, List<PlanningResult> results,
            List<com.aistudio.production.contract.ProductionSpec.Reference> references, List<PlannedShot> shots) {}

    private final ProductionRequestService service;
    private final MediaCueReviews cueReviews;

    private final MediaMotionReviews motionReviews;

    ProductionRequestController(ProductionRequestService service, MediaCueReviews cueReviews, MediaMotionReviews motionReviews) {
        this.service = service;
        this.cueReviews = cueReviews;
        this.motionReviews = motionReviews;
    }

    record CueApproval(@NotNull @Pattern(regexp = "[0-9a-f]{64}") String sourceSha256,
            @NotNull @jakarta.validation.constraints.Size(min = 1, max = 400)
            java.util.Map<String, @NotNull @Min(0) @Max(60_000) Integer> positions) {}

    @GetMapping("/{id}/cue-review")
    MediaCueReviews.Review cueReview(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id) {
        var review = cueReviews.get(ApiId.parse("id", id), CurrentActor.principal().id());
        if (review == null) {
            throw new com.aistudio.shared.api.ApiException(com.aistudio.shared.api.ErrorCode.RESOURCE_NOT_FOUND);
        }
        return review;
    }

    @PostMapping("/{id}/cue-review")
    MediaCueReviews.Review approveCues(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id,
            @Valid @RequestBody CueApproval body) {
        return cueReviews.approve(ApiId.parse("id", id), CurrentActor.principal().id(), body.sourceSha256(),
                body.positions());
    }

    record MotionApproval(@NotNull @Pattern(regexp = "[0-9a-f]{64}") String sourceSha256,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 80) String sceneId,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 500) String reason) {}

    @GetMapping("/{id}/motion-review")
    MediaMotionReviews.Review motionReview(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id) {
        return motionReviews.get(ApiId.parse("id", id), CurrentActor.principal().id());
    }

    @PostMapping("/{id}/motion-review")
    MediaMotionReviews.Review approveMotion(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id,
            @Valid @RequestBody MotionApproval body) {
        return motionReviews.approve(ApiId.parse("id", id), CurrentActor.principal().id(), body.sourceSha256(),
                body.sceneId(), body.reason().strip());
    }

    /** @param requiredChecks required server checks the held script fails; while any is listed it cannot be approved */
    record Hold(ProductionStage stage, String code, String subject, String subjectSha256, boolean approvable,
            Object script, Object verdict, List<String> assetIds, List<String> requiredChecks) {}

    record HoldDecision(@NotNull @Pattern(regexp = "[A-Z_]{1,64}") String code,
            @NotNull @Pattern(regexp = "[0-9a-f]{64}") String subjectSha256, @NotNull Boolean approve,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 500) String reason) {}

    @GetMapping("/{id}/hold")
    Hold hold(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id) {
        return service.hold(CurrentActor.principal().id(), ApiId.parse("id", id));
    }

    @PostMapping("/{id}/hold")
    Detail decideHold(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id, @Valid @RequestBody HoldDecision body) {
        return service.decideHold(CurrentActor.principal().id(), ApiId.parse("id", id), body.code(),
                body.subjectSha256(), body.approve(), body.reason().strip());
    }

    @GetMapping
    PageResponse<ListItem> list(@RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(CurrentActor.principal().id(), new PageQuery(page, size));
    }

    @PostMapping
    ResponseEntity<Summary> create(
            @RequestHeader("Idempotency-Key") @Pattern(regexp = IdempotentCommands.KEY_PATTERN) String key,
            @Valid @RequestBody Create body) {
        var result = service.create(CurrentActor.principal().id(), ApiId.parse("channelId", body.channelId()),
                body.contentType(), key, body.selectionMode(), body.candidateCount(), Boolean.TRUE.equals(body.mediaEnabled()),
                body.pipelineVersion());
        String id = Long.toString(result.request().id());
        Summary summary = new Summary(id, result.request().status());
        return result.replayed() ? ResponseEntity.ok(summary)
                : ResponseEntity.created(URI.create("/api/v1/production-requests/" + id)).body(summary);
    }

    @GetMapping("/{id}")
    Detail get(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id) {
        return service.get(CurrentActor.principal().id(), ApiId.parse("id", id));
    }

    @PostMapping("/{id}/cancel")
    Detail cancel(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id) {
        return service.cancel(CurrentActor.principal().id(), ApiId.parse("id", id));
    }

    @GetMapping("/{id}/planning")
    Planning planning(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id) {
        return service.planning(CurrentActor.principal().id(), ApiId.parse("id", id));
    }

    @GetMapping("/{id}/evidence")
    java.util.List<com.aistudio.production.research.ResearchEvidence.PackView> evidence(
            @PathVariable @Pattern(regexp = ApiId.PATTERN) String id) {
        return service.evidence(CurrentActor.principal().id(), ApiId.parse("id", id));
    }

    @GetMapping("/{id}/discovery")
    Discovery discovery(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id) {
        return service.discovery(CurrentActor.principal().id(), ApiId.parse("id", id));
    }

    @PostMapping("/{id}/selection")
    Discovery choose(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id, @Valid @RequestBody Choose choice) {
        return service.choose(CurrentActor.principal().id(), ApiId.parse("id", id), choice.candidateId(),
                choice.version(), choice.batchToken(), Boolean.TRUE.equals(choice.confirmReview()));
    }
}
