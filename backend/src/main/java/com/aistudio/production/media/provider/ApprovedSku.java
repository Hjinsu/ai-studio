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
 */
public record ApprovedSku(boolean enabled, String namespace, String sku, Output output, String endpoint,
        String priceVersion, String currency, Map<Unit, BigDecimal> unitPrices, Instant validUntil,
        boolean maximumChargeVerified, boolean billingReconciled, Rights rights, String queueAppPath) {
    public enum Unit { INPUT_TOKEN_PER_MILLION, OUTPUT_TOKEN_PER_MILLION, MEGAPIXEL, SECOND }

    /** Usage-rights evidence for supplier output. All text fields are required for publication. */
    public record Rights(String license, String evidenceRef, String verifiedBy, Instant verifiedAt, String conditions) {
        boolean complete() {
            return present(license) && present(evidenceRef) && present(verifiedBy) && verifiedAt != null
                    && conditions != null;
        }
    }

    private static final Pattern IDENT = Pattern.compile("[a-z0-9][a-z0-9._/-]{0,95}");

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

    BigDecimal price(Unit unit) {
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
            return "PROVIDER_MAX_CHARGE_UNVERIFIED";
        }
        if (!billingReconciled) {
            return "PROVIDER_BILLING_UNRECONCILED";
        }
        if (rights == null || !rights.complete()) {
            return "PROVIDER_RIGHTS_UNVERIFIED";
        }
        return null;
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
