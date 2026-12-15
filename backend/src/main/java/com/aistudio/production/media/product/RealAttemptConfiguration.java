package com.aistudio.production.media.product;

import java.math.BigDecimal;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.aistudio.budget.ExchangeRateService;
import com.aistudio.production.contract.AttemptStageWork;
import com.aistudio.production.cost.EffectAttemptService;
import com.aistudio.production.execution.ProductionHolds;
import com.aistudio.production.media.provider.MediaSuppliers;
import com.aistudio.production.script.ScriptApprovalService;

/** REAL and fixture suppliers belong to separate installations. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "ai-studio.production.media.real-attempt-suppliers", havingValue = "true")
@ConditionalOnProperty(name = "ai-studio.production.media.attempt-fake-suppliers", havingValue = "false",
        matchIfMissing = true)
class RealAttemptConfiguration {
    @Bean
    AttemptStageWork realAttemptStageWork(EffectAttemptService attempts, ScriptApprovalService scripts, AttemptPlans plans,
            StageSupport support, ProductionHolds holds, AttemptMedia media, NanoBananaSceneImages nano,
            MediaSuppliers suppliers, ExchangeRateService rates, OperationalVision vision, CharacterReferences references,
            @Value("${ai-studio.production.media.real-dispatch-enabled:false}") boolean dispatchEnabled) {
        var provider = new RealAttemptSuppliers(suppliers, rates, attempts, media, support, dispatchEnabled).withVision(vision)
                .withReferences(references);
        var unusedFixturePrices = new AttemptMediaWork.Prices(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO);
        return new AttemptMediaWork(attempts, scripts, plans, provider, unusedFixturePrices, holds, media, nano);
    }
}
