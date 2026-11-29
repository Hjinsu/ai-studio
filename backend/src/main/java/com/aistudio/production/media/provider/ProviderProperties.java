package com.aistudio.production.media.provider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

import com.aistudio.production.contract.ProductionMediaSupplier.Output;

/**
 * Approved supplier SKUs. Empty by default, so no adapter can quote or dispatch until an operator configures an
 * approved SKU with its price version, evidence flags and rights record. Credentials are read from the named
 * environment variables at call time and are never part of this configuration.
 */
@ConfigurationProperties(prefix = "ai-studio.production.media.providers")
public record ProviderProperties(String geminiKeyEnv, String falKeyEnv, List<Sku> skus) {
    public record Sku(Boolean enabled, String namespace, String sku, Output output, String endpoint,
            String priceVersion, String currency, Map<ApprovedSku.Unit, BigDecimal> unitPrices, Instant validUntil,
            Boolean maximumChargeVerified, Boolean billingReconciled, String rightsLicense, String rightsEvidenceRef,
            String rightsVerifiedBy, Instant rightsVerifiedAt, String rightsConditions, String queueAppPath) {
        ApprovedSku approved() {
            ApprovedSku.Rights rights = rightsLicense == null ? null : new ApprovedSku.Rights(rightsLicense,
                    rightsEvidenceRef, rightsVerifiedBy, rightsVerifiedAt, rightsConditions);
            return new ApprovedSku(Boolean.TRUE.equals(enabled), namespace, sku, output, endpoint, priceVersion,
                    currency, unitPrices == null ? Map.of() : unitPrices, validUntil,
                    Boolean.TRUE.equals(maximumChargeVerified), Boolean.TRUE.equals(billingReconciled), rights,
                    queueAppPath);
        }
    }

    public ProviderProperties {
        geminiKeyEnv = geminiKeyEnv == null || geminiKeyEnv.isBlank() ? "GEMINI_API_KEY" : geminiKeyEnv;
        falKeyEnv = falKeyEnv == null || falKeyEnv.isBlank() ? "FAL_KEY" : falKeyEnv;
        skus = skus == null ? List.of() : List.copyOf(skus);
    }
}
