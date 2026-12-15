package com.aistudio.production.media.provider;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.aistudio.production.contract.ProductionMediaSupplier.Output;
import com.aistudio.production.contract.ProductionMediaSupplier.Quote;
import com.aistudio.production.media.provider.ApprovedSku.Unit;

/**
 * Canonical supplier inputs frozen on a media item. The three identity fields ({@code providerNamespace},
 * {@code sku}, {@code priceVersion}) are the ones the shared cost port compares with the quote. Every bound that
 * changes the bill is explicit here, so the maximum charge is computed from the frozen input alone.
 */
public final class ProviderInputs {
    public static final int SCHEMA = 1;
    /** Fixed request overhead allowance for the TTS input token bound (role markers, annotations). */
    static final int TTS_INPUT_OVERHEAD_TOKENS = 256;

    private ProviderInputs() {}

    public record Part(String segmentId, String text, String style) {
        public Part {
            requireText(segmentId, 64);
            requireText(text, 4000);
            requireText(style, 2000);
        }
    }

    /** Whole-script single-voice narration. Tokens are bounded by the UTF-8 size of all sent text. */
    public record Narration(int schemaVersion, String providerNamespace, String sku, String priceVersion,
            String voice, String language, int maxInputTokens, int maxOutputTokens, List<Part> parts) {
        public Narration {
            parts = List.copyOf(parts);
            identity(schemaVersion, providerNamespace, sku, priceVersion);
            requireText(voice, 64);
            requireText(language, 16);
            if (parts.isEmpty() || parts.size() > 40 || maxOutputTokens < 1 || maxOutputTokens > 4000
                    || maxInputTokens < sentBytes(parts) + TTS_INPUT_OVERHEAD_TOKENS || maxInputTokens > 32000) {
                throw new IllegalArgumentException("Invalid narration bounds");
            }
        }

        public static int sentBytes(List<Part> parts) {
            return parts.stream().mapToInt(p -> p.text().getBytes(StandardCharsets.UTF_8).length
                    + p.style().getBytes(StandardCharsets.UTF_8).length).sum();
        }
    }

    public record Image(int schemaVersion, String providerNamespace, String sku, String priceVersion, String sceneId,
            String prompt, int width, int height, int steps, long seed) {
        public Image {
            identity(schemaVersion, providerNamespace, sku, priceVersion);
            requireText(sceneId, 64);
            requireText(prompt, 2000);
            if (width < 256 || height < 256 || width > 1440 || height > 2560 || width % 16 != 0 || height % 16 != 0
                    || height <= width || steps < 1 || steps > 12 || seed < 0) {
                throw new IllegalArgumentException("Invalid image bounds; portrait output is required");
            }
        }

        long billedMegapixels() {
            return (long) Math.ceil((double) width * height / 1_000_000d);
        }
    }

    public static final String NANO_BANANA_EDIT = "fal-ai/nano-banana-2/edit";
    /** The text-to-image endpoint of the same model, for shots without a character (no reference image). */
    public static final String NANO_BANANA_TEXT = "fal-ai/nano-banana-2";

    public static boolean nanoBanana(String endpoint) {
        return NANO_BANANA_EDIT.equals(endpoint) || NANO_BANANA_TEXT.equals(endpoint);
    }

    public record ImageText(int schemaVersion, String providerNamespace, String sku, String priceVersion,
            String sceneId, String prompt) {
        public ImageText {
            identity(schemaVersion, providerNamespace, sku, priceVersion);
            requireText(sceneId, 64);
            requireText(prompt, 4000);
        }
    }

    public record ImageEdit(int schemaVersion, String providerNamespace, String sku, String priceVersion,
            String sceneId, String prompt, List<String> referenceSha256, List<String> referenceIdentity) {
        public ImageEdit {
            identity(schemaVersion, providerNamespace, sku, priceVersion);
            requireText(sceneId, 64);
            requireText(prompt, 4000);
            referenceSha256 = List.copyOf(referenceSha256);
            referenceIdentity = List.copyOf(referenceIdentity);
            if (referenceSha256.isEmpty() || referenceSha256.size() > 14 || referenceIdentity.size() != referenceSha256.size()
                    || referenceSha256.stream().anyMatch(hash -> !hash.matches("[0-9a-f]{64}"))) {
                throw new IllegalArgumentException("Invalid reference image set");
            }
        }
    }

    public static final String KLEIN_TEXT = "blackforestlabs/flux-3/klein/text-to-image";
    public static final String KLEIN_EDIT = "blackforestlabs/flux-3/klein/edit-image";
    public static final String LONGCAT = "fal-ai/longcat-video/distilled/image-to-video/720p";

    static boolean klein(String endpoint) {
        return KLEIN_TEXT.equals(endpoint) || KLEIN_EDIT.equals(endpoint);
    }

    public record KleinImage(int schemaVersion, String providerNamespace, String sku, String priceVersion,
            String sceneId, String prompt, int width, int height, List<String> referenceSha256) {
        public KleinImage {
            identity(schemaVersion, providerNamespace, sku, priceVersion);
            requireText(sceneId, 64);
            Objects.requireNonNull(prompt);
            referenceSha256 = List.copyOf(referenceSha256);
            if (width < 256 || height < 256 || width > 4096 || height > 4096 || width % 16 != 0 || height % 16 != 0
                    || !klein(sku) || KLEIN_EDIT.equals(sku) != !referenceSha256.isEmpty()
                    || referenceSha256.size() > 10 || referenceSha256.stream().anyMatch(hash -> !validHash(hash))) {
                throw new IllegalArgumentException("Invalid Klein image size or references");
            }
        }
    }

    public record LongCatVideo(int schemaVersion, String providerNamespace, String sku, String priceVersion,
            String sceneId, String prompt, String startFrameSha256, int frames, int fps) {
        public LongCatVideo {
            identity(schemaVersion, providerNamespace, sku, priceVersion);
            requireText(sceneId, 64);
            Objects.requireNonNull(prompt);
            if (!LONGCAT.equals(sku) || !validHash(startFrameSha256) || frames < 17 || frames > 961
                    || fps < 1 || fps > 60) {
                throw new IllegalArgumentException("Invalid LongCat input");
            }
        }
    }

    private static boolean validHash(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }

    public record Video(int schemaVersion, String providerNamespace, String sku, String priceVersion, String sceneId,
            String prompt, String negativePrompt, String startFrameSha256, int durationSeconds, String resolution) {
        public Video {
            identity(schemaVersion, providerNamespace, sku, priceVersion);
            requireText(sceneId, 64);
            requireText(prompt, 2000);
            Objects.requireNonNull(negativePrompt);
            if (negativePrompt.length() > 1000 || startFrameSha256 == null
                    || !startFrameSha256.matches("[0-9a-f]{64}") || durationSeconds < 2 || durationSeconds > 10
                    || !"720p".equals(resolution)) {
                throw new IllegalArgumentException("Invalid video bounds");
            }
        }
    }

    /**
     * Clip lengths the image-to-video model accepts and the app may request (seconds). The supplier schema of
     * {@code wan/v2.6/image-to-video/flash} lists 5, 10 and 15; the first operation uses 5 and 10 only. The quote,
     * the reservation, the frozen input and the request payload all use this generated length, never the edited one.
     */
    public static final java.util.List<Integer> VIDEO_SECONDS = java.util.List.of(5, 10);

    /** Maximum charge of the frozen input under the approved price, rounded up to the supplier's minor unit. */
    public static Quote quote(ApprovedSku sku, Object input, Instant now) {
        String blocked = sku.dispatchBlocker(now);
        if (blocked != null) {
            throw new ProviderBlocked(blocked, "Supplier SKU is not approved for dispatch");
        }
        BigDecimal maximum = switch (input) {
            case Narration n -> {
                require(sku, Output.NARRATION, n.providerNamespace(), n.sku(), n.priceVersion());
                yield perMillion(n.maxInputTokens(), sku.price(Unit.INPUT_TOKEN_PER_MILLION))
                        .add(perMillion(n.maxOutputTokens(), sku.price(Unit.OUTPUT_TOKEN_PER_MILLION)));
            }
            case Image i -> {
                require(sku, Output.IMAGE, i.providerNamespace(), i.sku(), i.priceVersion());
                yield sku.price(Unit.MEGAPIXEL).multiply(BigDecimal.valueOf(i.billedMegapixels()));
            }
            case ImageEdit i -> {
                require(sku, Output.IMAGE, i.providerNamespace(), i.sku(), i.priceVersion());
                yield sku.price(Unit.IMAGE);
            }
            case ImageText i -> {
                require(sku, Output.IMAGE, i.providerNamespace(), i.sku(), i.priceVersion());
                yield sku.price(Unit.IMAGE);
            }
            case KleinImage i -> {
                require(sku, Output.IMAGE, i.providerNamespace(), i.sku(), i.priceVersion());
                var bounds = generationBounds(sku, i.prompt());
                var price = bounds.imageSizePrices().get(i.width() + "x" + i.height());
                if (price == null) {
                    throw new ProviderBlocked("PROVIDER_PRICE_UNIT_MISSING", "No verified price for this image size");
                }
                yield price;
            }
            case LongCatVideo v -> {
                require(sku, Output.IMAGE_TO_VIDEO, v.providerNamespace(), v.sku(), v.priceVersion());
                var bounds = generationBounds(sku, v.prompt());
                var billableFrames = bounds.billedFrameBounds().get(v.frames());
                if (billableFrames == null || v.fps() != 30) {
                    throw new ProviderBlocked("PROVIDER_PRICE_UNIT_MISSING", "No verified billing bound for this frame configuration");
                }
                yield sku.price(Unit.SECOND).multiply(BigDecimal.valueOf(billableFrames))
                        .divide(BigDecimal.valueOf(30), 6, RoundingMode.CEILING);
            }
            case Video v -> {
                require(sku, Output.IMAGE_TO_VIDEO, v.providerNamespace(), v.sku(), v.priceVersion());
                if (!VIDEO_SECONDS.contains(v.durationSeconds())) {
                    // Blocked before any reservation; an older frozen input keeps parsing so its sent job recovers.
                    throw new ProviderBlocked("PROVIDER_VIDEO_DURATION_UNSUPPORTED",
                            "Requested clip length is not an accepted supplier duration");
                }
                yield sku.price(Unit.SECOND).multiply(BigDecimal.valueOf(v.durationSeconds()));
            }
            default -> throw new IllegalArgumentException("Unsupported supplier input");
        };
        if (maximum.signum() <= 0) {
            throw new ProviderBlocked("PROVIDER_PRICE_INVALID", "Maximum charge must be positive");
        }
        var acceptance = sku.dispatchesUnderRiskAcceptance() ? sku.maximumChargeRisk() : null;
        var approval = acceptance == null ? null
                : new com.aistudio.production.contract.ProductionMediaSupplier.RiskApproval(acceptance.contract(),
                        acceptance.acceptedBy(), acceptance.acceptedAt(), acceptance.acceptedUntil(), acceptance.decisionRef());
        return new Quote(sku.sku(), sku.priceVersion(), sku.currency(), maximum.setScale(6, RoundingMode.CEILING),
                approval == null ? sku.validUntil() : approval.acceptedUntil(), approval);
    }

    private static ApprovedSku.GenerationBounds generationBounds(ApprovedSku sku, String prompt) {
        var bounds = sku.generationBounds();
        if (bounds == null) {
            throw new ProviderBlocked("PROVIDER_GENERATION_BOUNDS_UNVERIFIED", "Missing verified generation bounds");
        }
        if (prompt.isBlank() || prompt.codePointCount(0, prompt.length()) > bounds.promptMaxCharacters()) {
            throw new ProviderBlocked("PROVIDER_PROMPT_LENGTH", "Prompt is empty or exceeds the verified model limit");
        }
        return bounds;
    }

    static BigDecimal perMillion(long units, BigDecimal price) {
        return price.multiply(BigDecimal.valueOf(units)).divide(BigDecimal.valueOf(1_000_000), 9, RoundingMode.CEILING);
    }

    static void require(ApprovedSku sku, Output output, String namespace, String id, String priceVersion) {
        if (sku.output() != output || !sku.namespace().equals(namespace) || !sku.sku().equals(id)
                || !sku.priceVersion().equals(priceVersion)) {
            throw new ProviderBlocked("PROVIDER_INPUT_MISMATCH", "Frozen input differs from the approved SKU");
        }
    }

    private static void identity(int schemaVersion, String namespace, String sku, String priceVersion) {
        if (schemaVersion != SCHEMA) {
            throw new IllegalArgumentException("Unsupported supplier input schema");
        }
        requireText(namespace, 96);
        requireText(sku, 96);
        requireText(priceVersion, 64);
    }

    private static void requireText(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) {
            throw new IllegalArgumentException("Invalid supplier input text");
        }
    }
}
