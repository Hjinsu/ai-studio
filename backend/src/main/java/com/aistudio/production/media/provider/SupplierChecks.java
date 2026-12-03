package com.aistudio.production.media.provider;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.Supplier;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.ProductionMediaSupplier.Permit;
import com.aistudio.production.contract.ProductionMediaSupplier.Quote;

/** Pre-network checks shared by the suppliers. A failure here means nothing was sent. */
final class SupplierChecks {
    private SupplierChecks() {}

    /** The permit must cover this exact frozen input under a quote at least as high as the current maximum. */
    static void permit(ApprovedSku sku, Permit permit, String bound, String canonical, Quote current) {
        Quote quote = permit.quote();
        if (!bound.equals(canonical) || !permit.inputSha256().equals(CanonicalJson.sha256Hex(canonical))
                || !quote.sku().equals(sku.sku()) || !quote.priceVersion().equals(sku.priceVersion())
                || !quote.currency().equals(sku.currency())
                || quote.maximumAmount().compareTo(current.maximumAmount()) < 0
                || !quote.validUntil().equals(current.validUntil())
                || !java.util.Objects.equals(quote.riskApproval(), current.riskApproval())) {
            throw new ProviderBlocked("PROVIDER_PERMIT_MISMATCH", "Permit does not cover the frozen input");
        }
    }

    /** Reads the credential at call time. Its value is never logged, stored or echoed in errors. */
    static String key(Supplier<String> key, String format) {
        String value = key == null ? null : key.get();
        if (value == null || !value.matches(format)) {
            throw new ProviderBlocked("PROVIDER_CREDENTIAL_UNAVAILABLE", "Supplier credential missing or malformed");
        }
        return value;
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
