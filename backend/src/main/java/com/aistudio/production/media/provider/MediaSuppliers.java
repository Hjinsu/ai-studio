package com.aistudio.production.media.provider;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import com.aistudio.production.contract.ProductionMediaSupplier;
import com.aistudio.production.contract.RealMediaProfile.SupplierMode;
import com.aistudio.production.contract.ProductionMediaSupplier.Output;
import com.aistudio.production.contract.ProductionMediaSupplier.Quote;

import tools.jackson.databind.json.JsonMapper;

/**
 * Resolves the approved adapter for a frozen supplier input. Suppliers are bound to one frozen input, so recovery
 * of an existing job polls and retrieves with exactly the units and checks of the original submission.
 * Text-to-video and any SKU without an adapter are refused.
 */
public final class MediaSuppliers {
    private final Map<String, ApprovedSku> skus;
    private final ProviderHttp http;
    private final Supplier<String> geminiKey;
    private final Supplier<String> falKey;
    private final Supplier<String> falBillingKey;
    private final JsonMapper json;
    private final Clock clock;

    public MediaSuppliers(List<ApprovedSku> approved, ProviderHttp http, Supplier<String> geminiKey,
            Supplier<String> falKey, JsonMapper json, Clock clock) {
        this(approved, http, geminiKey, falKey, falKey, json, clock);
    }

    public MediaSuppliers(List<ApprovedSku> approved, ProviderHttp http, Supplier<String> geminiKey,
            Supplier<String> falKey, Supplier<String> falBillingKey, JsonMapper json, Clock clock) {
        Map<String, ApprovedSku> map = new LinkedHashMap<>();
        for (ApprovedSku sku : approved) {
            if (map.put(sku.namespace() + "|" + sku.sku(), sku) != null) {
                throw new IllegalArgumentException("Duplicate approved SKU " + sku.sku());
            }
        }
        this.skus = Map.copyOf(map);
        this.http = http;
        this.geminiKey = geminiKey;
        this.falKey = falKey;
        this.falBillingKey = falBillingKey;
        this.json = json;
        this.clock = clock;
    }

    public SupplierMode mode() {
        return http instanceof FakeProviderHttp ? SupplierMode.FAKE : SupplierMode.REAL;
    }

    public Optional<ApprovedSku> sku(String namespace, String sku) {
        return Optional.ofNullable(skus.get(namespace + "|" + sku));
    }

    /** Whether an approved SKU passes every paid-dispatch gate now (price window, charge, billing, rights). */
    public boolean dispatchable(String namespace, String sku) {
        return sku(namespace, sku).map(approved -> approved.dispatchBlocker(clock.instant()) == null).orElse(false);
    }

    public List<ApprovedSku> approved() {
        return List.copyOf(skus.values());
    }

    /** Adapter bound to the frozen input; nothing is sent until the shared cost port issues a permit. */
    public ProductionMediaSupplier bind(String canonicalInput, FalQueueSupplier.StartFrames frames) {
        var node = json.readTree(canonicalInput);
        String namespace = node.path("providerNamespace").asString("");
        String id = node.path("sku").asString("");
        ApprovedSku sku = sku(namespace, id).orElseThrow(() -> new ProviderBlocked("PROVIDER_SKU_UNAPPROVED",
                "No approved SKU for the frozen input"));
        if (sku.output() == Output.TEXT_TO_VIDEO) {
            throw new ProviderBlocked("PROVIDER_T2V_DISABLED", "Text-to-video is disabled");
        }
        return switch (sku.output()) {
            case NARRATION -> new GeminiTtsSupplier(sku, canonicalInput, http, geminiKey, json, clock);
            case IMAGE, IMAGE_TO_VIDEO -> new FalQueueSupplier(sku, canonicalInput, http, falKey, falBillingKey, json, clock, frames);
            case TEXT_TO_VIDEO -> throw new IllegalStateException();
        };
    }

    public FalQueueSupplier referenceImage(String canonicalInput, FalQueueSupplier.StartFrames references) {
        return nanoImage(ProviderInputs.NANO_BANANA_EDIT, canonicalInput, references);
    }

    /** The Nano Banana supplier of one approved endpoint: the edit route or the text-to-image route. */
    public FalQueueSupplier nanoImage(String endpoint, String canonicalInput, FalQueueSupplier.StartFrames references) {
        if (!ProviderInputs.nanoBanana(endpoint)) {
            throw new IllegalArgumentException("Not a Nano Banana endpoint");
        }
        var sku = sku("fal", endpoint).orElseThrow(() ->
                new ProviderBlocked("PROVIDER_SKU_UNAPPROVED", "Nano image SKU is not approved"));
        return new FalQueueSupplier(sku, canonicalInput, http, falKey, falBillingKey, json, clock, references);
    }

    /**
     * Approved price of one reference image, without the dispatch gates: the budget still reserved for later work. Every
     * send quotes again with all gates ({@link FalQueueSupplier#quote()}).
     */
    public Optional<Quote> referenceImageEstimate() {
        return nanoImageEstimate(ProviderInputs.NANO_BANANA_EDIT);
    }

    public Optional<Quote> nanoImageEstimate(String endpoint) {
        return sku("fal", endpoint).map(sku -> new Quote(sku.sku(), sku.priceVersion(),
                sku.currency(), sku.price(ApprovedSku.Unit.IMAGE),
                sku.validUntil()));
    }

    /** Maximum charge of a frozen input, with every dispatch gate applied. */
    public Quote quote(String canonicalInput, FalQueueSupplier.StartFrames frames) {
        return switch (bind(canonicalInput, frames)) {
            case GeminiTtsSupplier tts -> {
                var quote = tts.quote();
                tts.credential();
                yield quote;
            }
            case FalQueueSupplier fal -> {
                var quote = fal.quote();
                fal.credential();
                fal.billingCredential();
                yield quote;
            }
            default -> throw new IllegalStateException();
        };
    }
}
