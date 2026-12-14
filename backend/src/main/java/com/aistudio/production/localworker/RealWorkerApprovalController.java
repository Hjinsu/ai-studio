package com.aistudio.production.localworker;

import java.time.Instant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.aistudio.security.CurrentActor;
import com.aistudio.shared.api.ApiId;

@RestController
@RequestMapping("/api/v1/operating-worker")
class RealWorkerApprovalController {
    private final RealWorkerApprovals approvals;

    RealWorkerApprovalController(RealWorkerApprovals approvals) {
        this.approvals = approvals;
    }

    record FeatureChange(@NotNull @Min(0) Integer version, @NotNull RealWorkerApprovals.Level level,
            @Pattern(regexp = "[0-9a-f]{64}") String readinessSha256, Instant expiresAt,
            @jakarta.validation.constraints.Size(min = 1, max = 2)
            java.util.List<@NotNull @Pattern(regexp = "CLAUDE|CODEX") String> engines) {}

    record SingleTrial(@NotNull @Pattern(regexp = "DISCOVER|RESEARCH|SCRIPT|SCENES|EDIT") String task,
            @NotNull @Min(0) Integer featureVersion, @NotNull Instant expiresAt) {}

    @GetMapping("/execution-policy")
    RealWorkerApprovals.Overview feature() {
        CurrentActor.principal();
        return approvals.overview();
    }

    @GetMapping("/requests/{id}/real-grant")
    RealWorkerApprovals.RequestView requestGrant(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id) {
        CurrentActor.principal();
        return approvals.requestView(ApiId.parse("id", id));
    }

    @PostMapping("/execution-policy")
    RealWorkerApprovals.Feature setFeature(@Valid @RequestBody FeatureChange input) {
        return approvals.setFeature(CurrentActor.actor(), input.version(), input.level(),
                input.readinessSha256(), input.expiresAt(), input.engines());
    }

    @PostMapping("/requests/{id}/single-trial")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void grantL1(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id, @Valid @RequestBody SingleTrial trial) {
        approvals.grantL1(CurrentActor.actor(), ApiId.parse("id", id), trial.task(), trial.featureVersion(),
                trial.expiresAt());
    }

    @PostMapping("/requests/{id}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id) {
        approvals.revoke(CurrentActor.actor(), ApiId.parse("id", id));
    }
}
