package com.aistudio.production.localworker;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.aistudio.security.CurrentActor;
import com.aistudio.shared.api.ApiId;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** The local Worker's automatic progress of one request, and its resume by the request's owner (V2-05C). */
@RestController
@Validated
@RequestMapping("/api/v1/production-requests")
class LocalWorkerAutomationController {
    private final LocalWorkerAutomation automation;

    LocalWorkerAutomationController(LocalWorkerAutomation automation) {
        this.automation = automation;
    }

    record Resume(@NotNull @Min(0) Integer version, @NotNull Boolean confirmEnded) {}

    @GetMapping("/{id}/automation")
    LocalWorkerAutomation.View get(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id) {
        return automation.view(ApiId.parse("id", id), CurrentActor.principal().id());
    }

    @PostMapping("/{id}/automation/resume")
    LocalWorkerAutomation.View resume(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id,
            @Valid @RequestBody Resume body) {
        return automation.resume(ApiId.parse("id", id), CurrentActor.principal().id(), body.version(),
                body.confirmEnded());
    }
}
