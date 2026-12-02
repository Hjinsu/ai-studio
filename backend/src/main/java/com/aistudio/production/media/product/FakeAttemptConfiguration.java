package com.aistudio.production.media.product;

import java.math.BigDecimal;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.aistudio.production.contract.AttemptStageWork;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.cost.EffectAttemptService;
import com.aistudio.production.execution.ProductionHolds;
import com.aistudio.production.script.ScriptApprovalService;

import tools.jackson.databind.json.JsonMapper;

/**
 * Runs {@code v2-media-3} with {@link FakeAttemptSuppliers}. Off by default: without an {@link AttemptStageWork} such
 * requests are never claimed. Only requests frozen in the FAKE supplier mode are worked on.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty("ai-studio.production.media.attempt-fake-suppliers")
class FakeAttemptConfiguration {
    @Bean
    AttemptStageWork fakeAttemptStageWork(EffectAttemptService attempts, ScriptApprovalService scripts, AttemptPlans plans,
            StageSupport support, JsonMapper json, ProductionHolds holds, AttemptMedia media,
            CharacterReferences references) {
        return new AttemptMediaWork(attempts, scripts, requestId -> {
            if (plans.profile(requestId).supplierMode() != RealMediaProfile.SupplierMode.FAKE) {
                throw MediaFailure.blocked("MEDIA_SUPPLIER_MODE_MISMATCH", "The request was not created for fake suppliers");
            }
            var plan = plans.load(requestId);
            plan.catalog().stream().filter(reference -> reference.approved()).forEach(references::read); // before any call
            return plan;
        }, new FakeAttemptSuppliers(support, json, references), new AttemptMediaWork.Prices(new BigDecimal("100"),
                new BigDecimal("60"), new BigDecimal("20"), new BigDecimal("10")), holds, media);
    }
}
