package com.aistudio.production.api;

import com.aistudio.content.command.IdempotentCommands;
import com.aistudio.production.media.product.NanoBananaSceneImages;
import com.aistudio.security.CurrentActor;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ApiId;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ProductionChargeRecoveryController {
    record ChargeVerification(@NotBlank @Pattern(regexp = "[0-9a-f]{64}") String storedProofSha256,
            @NotBlank @Pattern(regexp = "[A-Za-z0-9-]{8,128}") String providerRequestId,
            @NotBlank @Size(max = 500) String reason) {

        @JsonAnySetter
        void unexpected(String field, Object value) {
            throw ApiException.validation(field, "unknown charge verification field");
        }
    }

    private final NanoBananaSceneImages images;

    ProductionChargeRecoveryController(NanoBananaSceneImages images) {
        this.images = images;
    }

    @PostMapping("/api/v1/production-requests/{id}/operations/{operationId}/charge-verification")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verifyCharge(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id,
            @PathVariable @Pattern(regexp = ApiId.PATTERN) String operationId,
            @RequestHeader("Idempotency-Key") @Pattern(regexp = IdempotentCommands.KEY_PATTERN) String key,
            @Valid @RequestBody ChargeVerification body) {
        var actor = CurrentActor.actor();
        images.resolveUnownedProof(ApiId.parse("id", id), ApiId.parse("operationId", operationId),
                body.storedProofSha256(), body.providerRequestId(), body.reason().strip(), key, actor);
    }
}
