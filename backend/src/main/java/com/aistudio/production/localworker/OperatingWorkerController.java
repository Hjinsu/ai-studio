package com.aistudio.production.localworker;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.aistudio.security.CurrentActor;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;

@RestController
@RequestMapping("/api/v1/operating-worker")
class OperatingWorkerController {
    private final OperatingWorkerApproval approval;

    OperatingWorkerController(OperatingWorkerApproval approval) {
        this.approval = approval;
    }

    record Confirm(@NotNull UUID bootId) {}

    @GetMapping
    OperatingWorkerApproval.Status status() {
        CurrentActor.principal();
        return approval.status();
    }

    @PostMapping("/start-confirmation")
    OperatingWorkerApproval.Status confirm(@Valid @RequestBody Confirm input) {
        if (!approval.confirm(CurrentActor.actor(), input.bootId().toString())) {
            throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET);
        }
        return approval.status();
    }
}
