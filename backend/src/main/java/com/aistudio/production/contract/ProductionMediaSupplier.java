package com.aistudio.production.contract;

import java.math.BigDecimal;
import java.time.Instant;

import com.aistudio.production.contract.MediaEffectPort.ProviderResult;

/** Supplier boundary. Only a committed server permit may be passed to submit. */
public interface ProductionMediaSupplier {
    enum Output { NARRATION, IMAGE, IMAGE_TO_VIDEO, TEXT_TO_VIDEO }
    enum JobState { PENDING, SUCCEEDED, FAILED, CANCELLED, UNKNOWN }

    record Capability(String namespace, String sku, Output output, boolean asynchronous,
            boolean cancellationSupported, int maxDurationMs, int maxWidth, int maxHeight) {}

    record RiskScope(String provider, String model, String sku, String priceVersion, Instant priceValidUntil,
            String scope) {}

    record RiskApproval(RiskScope contract, String acceptedBy, Instant acceptedAt, Instant acceptedUntil,
            String decisionRef) {}

    record Quote(String sku, String priceVersion, String currency, BigDecimal maximumAmount, Instant validUntil,
            RiskApproval riskApproval) {
        public Quote(String sku, String priceVersion, String currency, BigDecimal maximumAmount, Instant validUntil) {
            this(sku, priceVersion, currency, maximumAmount, validUntil, null);
        }
    }

    record RecoveryCharge(String sku, String priceVersion, String currency, BigDecimal maximumAmount) {
        public static RecoveryCharge fromQuote(Quote quote) {
            return new RecoveryCharge(quote.sku(), quote.priceVersion(), quote.currency(), quote.maximumAmount());
        }
    }

    record Permit(long operationId, String effectKey, String inputSha256, Quote quote) {}

    record JobId(String namespace, String value) {}

    sealed interface Submission permits Accepted, Completed, Unknown {}
    record Accepted(JobId jobId) implements Submission {}
    record Completed(ProviderResult result) implements Submission {}
    record Unknown() implements Submission {}

    record Observation(JobState state, Instant nextPollAt) {}

    Capability capability();

    record Binding(RealMediaProfile.SupplierMode mode, String route) {}

    default Binding binding() { return null; }

    Submission submit(Permit permit, String canonicalInput);

    Observation poll(JobId job);

    /** Retrieves the same job using the original reservation, independent of current dispatch approval. */
    ProviderResult retrieve(JobId job, RecoveryCharge charge, boolean evidenceOnly);
}
