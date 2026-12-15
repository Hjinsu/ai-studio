package com.aistudio.production.media.provider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import com.aistudio.production.contract.ProductionMediaSupplier.Output;

/**
 * One approved supplier SKU, loaded from configuration (never hard-coded in adapters). Dispatch also needs
 * documented evidence for the maximum charge, a reconciled real bill and verified usage rights; a missing piece of
 * evidence keeps the SKU quotable for display but blocks paid dispatch.
 *
 * <p>V2-05 policy: without a verified maximum charge, the one SKU listed in {@link #riskAcceptable} may still be
 * dispatched under a recorded user risk acceptance ({@code maximumChargeRisk}). The verification flag itself stays
 * {@code false}; every other gate (price window, reconciled bill, rights, per-request reservation and budget) still
 * applies, and an acceptance on any other SKU never opens dispatch.
 */
public record ApprovedSku(boolean enabled, String namespace, String sku, Output output, String endpoint,
        String priceVersion, String currency, Map<Unit, BigDecimal> unitPrices, Instant validUntil,
        boolean maximumChargeVerified, boolean billingReconciled, Rights rights, String queueAppPath,
        RiskAcceptance maximumChargeRisk, GenerationBounds generationBounds) {
    /** Supplier-verified bounds for a price version, independent of program storage limits. */
    public record GenerationBounds(int promptMaxCharacters, Map<String, BigDecimal> imageSizePrices,
            Map<Integer, Integer> billedFrameBounds) {
        public GenerationBounds {
            imageSizePrices = imageSizePrices == null ? Map.of() : Map.copyOf(imageSizePrices);
            billedFrameBounds = billedFrameBounds == null ? Map.of() : Map.copyOf(billedFrameBounds);
            if (promptMaxCharacters < 1 || imageSizePrices.values().stream().anyMatch(price -> price.signum() <= 0)
                    || billedFrameBounds.entrySet().stream().anyMatch(entry ->
                            entry.getKey() < 17 || entry.getKey() > 961 || entry.getValue() < entry.getKey())) {
                throw new IllegalArgumentException("Invalid verified bounds for supplier generation");
            }
        }
    }
    public enum Unit { INPUT_TOKEN_PER_MILLION, OUTPUT_TOKEN_PER_MILLION, MEGAPIXEL, IMAGE, SECOND }

    /** Usage-rights evidence for supplier output. All text fields are required for publication. */
    public record Rights(String license, String evidenceRef, String verifiedBy, Instant verifiedAt, String conditions) {
        boolean complete() {
            return present(license) && present(evidenceRef) && present(verifiedBy) && verifiedAt != null
                    && conditions != null;
        }
    }

    /**
     * A user's recorded decision to accept that the supplier documents no upper bound of the billed amount. It is
     * valid from {@code acceptedAt} until {@code acceptedUntil}, and never beyond the SKU's price window, so a new
     * price version needs a new decision. {@code decisionRef} points to the written decision (for example the
     * DECISIONS.md entry) and is recorded with every settled operation that relied on it.
     */
    public static final String GEMINI_TTS_RISK_SCOPE = "UNVERIFIED_MAXIMUM_CHARGE_NARRATION";

    public record RiskAcceptance(String acceptedBy, Instant acceptedAt, Instant acceptedUntil, String decisionRef,
            com.aistudio.production.contract.ProductionMediaSupplier.RiskScope contract) {
        boolean complete() {
            return present(acceptedBy) && present(decisionRef) && acceptedBy.length() <= 120
                    && decisionRef.length() <= 120 && acceptedAt != null && acceptedUntil != null
                    && acceptedAt.isBefore(acceptedUntil);
        }
    }

    /** The only SKU whose unverified maximum charge a user may accept (approved 2026-12-01). */
    static boolean riskAcceptable(String namespace, String sku, Output output) {
        return "gemini".equals(namespace) && "gemini-3.8-flash-tts".equals(sku) && output == Output.NARRATION;
    }

    private static final Pattern IDENT = Pattern.compile("[a-z0-9][a-z0-9._/-]{0,95}");

    /** An SKU without a user risk acceptance (every SKU before the V2-05 policy). */
    public ApprovedSku(boolean enabled, String namespace, String sku, Output output, String endpoint,
            String priceVersion, String currency, Map<Unit, BigDecimal> unitPrices, Instant validUntil,
            boolean maximumChargeVerified, boolean billingReconciled, Rights rights, String queueAppPath) {
        this(enabled, namespace, sku, output, endpoint, priceVersion, currency, unitPrices, validUntil,
                maximumChargeVerified, billingReconciled, rights, queueAppPath, null);
    }

    public ApprovedSku(boolean enabled, String namespace, String sku, Output output, String endpoint,
            String priceVersion, String currency, Map<Unit, BigDecimal> unitPrices, Instant validUntil,
            boolean maximumChargeVerified, boolean billingReconciled, Rights rights, String queueAppPath,
            RiskAcceptance maximumChargeRisk) {
        this(enabled, namespace, sku, output, endpoint, priceVersion, currency, unitPrices, validUntil,
                maximumChargeVerified, billingReconciled, rights, queueAppPath, maximumChargeRisk, null);
    }

    public ApprovedSku {
        Objects.requireNonNull(output);
        unitPrices = Map.copyOf(unitPrices);
        if (!IDENT.matcher(Objects.requireNonNullElse(namespace, "")).matches()
                || !IDENT.matcher(Objects.requireNonNullElse(sku, "")).matches()
                || !IDENT.matcher(Objects.requireNonNullElse(endpoint, "")).matches()
                || !present(priceVersion) || currency == null || !currency.matches("[A-Z]{3}")
                || validUntil == null || unitPrices.values().stream().anyMatch(p -> p == null || p.signum() < 0)) {
            throw new IllegalArgumentException("Invalid approved SKU");
        }
        if (queueAppPath != null && !IDENT.matcher(queueAppPath).matches()) {
            throw new IllegalArgumentException("Invalid queue application path");
        }
    }

    public BigDecimal price(Unit unit) {
        BigDecimal price = unitPrices.get(unit);
        if (price == null) {
            throw new ProviderBlocked("PROVIDER_PRICE_UNIT_MISSING", "Approved price lacks " + unit);
        }
        return price;
    }

    /** Returns the first reason paid dispatch is not allowed, or {@code null}. */
    public String dispatchBlocker(Instant now) {
        if (!enabled) {
            return "PROVIDER_DISABLED";
        }
        if (!validUntil.isAfter(now)) {
            return "PROVIDER_PRICE_EXPIRED";
        }
        if (!maximumChargeVerified) {
            if (maximumChargeRisk == null) {
                return "PROVIDER_MAX_CHARGE_UNVERIFIED";
            }
            if (!riskAcceptable(namespace, sku, output) || !sku.equals(endpoint)) {
                return "PROVIDER_RISK_ACCEPTANCE_OUT_OF_SCOPE";
            }
            var current = new com.aistudio.production.contract.ProductionMediaSupplier.RiskScope(
                    namespace, endpoint, sku, priceVersion, validUntil, GEMINI_TTS_RISK_SCOPE);
            if (!current.equals(maximumChargeRisk.contract()) || !maximumChargeRisk.complete()
                    || maximumChargeRisk.acceptedAt().isAfter(now)
                    || !maximumChargeRisk.acceptedUntil().isAfter(now)
                    || maximumChargeRisk.acceptedUntil().isAfter(validUntil)) {
                return "PROVIDER_RISK_ACCEPTANCE_INVALID";
            }
        }
        if (!billingReconciled) {
            return "PROVIDER_BILLING_UNRECONCILED";
        }
        if (rights == null || !rights.complete()) {
            return "PROVIDER_RIGHTS_UNVERIFIED";
        }
        return null;
    }

    /** True when a dispatch allowed by {@link #dispatchBlocker} relies on the user's risk acceptance. */
    public boolean dispatchesUnderRiskAcceptance() {
        return !maximumChargeVerified && maximumChargeRisk != null;
    }

    /** Rights record in the shape the shared media store requires; only issued for a verified SKU. */
    Map<String, Object> rightsRecord(String sourceSha256) {
        if (rights == null || !rights.complete()) {
            throw new ProviderBlocked("PROVIDER_RIGHTS_UNVERIFIED", "Supplier rights are not verified");
        }
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("source", namespace + ":" + endpoint);
        record.put("provider", namespace);
        record.put("license", rights.license());
        record.put("evidenceRef", rights.evidenceRef());
        record.put("verifiedBy", rights.verifiedBy());
        record.put("verifiedAt", rights.verifiedAt().toString());
        record.put("commercialUse", true);
        record.put("publish", true);
        record.put("redistribution", false);
        record.put("conditions", rights.conditions());
        record.put("generated", true);
        record.put("sourceSha256", sourceSha256);
        return record;
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }
}
