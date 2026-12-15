package com.aistudio.production.contract;

import java.util.List;

import com.aistudio.channel.ChannelMediaOptions;

/** Request-frozen settings for the real media profile. The fixture profile remains separately decoded. */
public record RealMediaProfile(int version, long channelConfigId, String language, String voiceId,
        String audioStyle, boolean subtitlesEnabled, String priceVersion, ExecutionMode executionMode,
        List<String> approvedSkus, ChannelMediaOptions.CreativeProfile creativeProfile,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        String contentStrategy,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        String contentStrategySha256,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        FrozenPrompts prompts, SupplierMode supplierMode,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        List<ProductionSpec.Reference> references,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        com.aistudio.channel.AnimationProfile animation) {

    public RealMediaProfile(int version, long channelConfigId, String language, String voiceId, String audioStyle,
            boolean subtitlesEnabled, String priceVersion, ExecutionMode executionMode, List<String> approvedSkus,
            ChannelMediaOptions.CreativeProfile creativeProfile, String contentStrategy, String contentStrategySha256,
            FrozenPrompts prompts, SupplierMode supplierMode, List<ProductionSpec.Reference> references) {
        this(version, channelConfigId, language, voiceId, audioStyle, subtitlesEnabled, priceVersion, executionMode,
                approvedSkus, creativeProfile, contentStrategy, contentStrategySha256, prompts, supplierMode, references, null);
    }

    public RealMediaProfile withAnimation(com.aistudio.channel.AnimationProfile settings) {
        return new RealMediaProfile(2, channelConfigId, language, "OFF", audioStyle, false, priceVersion, executionMode,
                List.of(settings.imageModel(), settings.videoModel()), creativeProfile, contentStrategy, contentStrategySha256, prompts, supplierMode, references,
                settings);
    }

    public static final String PIPELINE = "v2-media-2";
    /** V2-05B: approved script first, effects through attempts (ADR-093). Off by default. */
    public static final String ATTEMPT_PIPELINE = "v2-media-3";
    public enum SupplierMode { FAKE, REAL }
    public enum ExecutionMode { USER_FILE_WORKER, EXPLICIT_LLM_API }

    private static final List<ProductionStage> STAGES = List.of(ProductionStage.DISCOVER, ProductionStage.SELECT,
            ProductionStage.RESEARCH, ProductionStage.SCRIPT, ProductionStage.SCENES, ProductionStage.TTS,
            ProductionStage.IMAGE, ProductionStage.SUBTITLE, ProductionStage.RENDER, ProductionStage.METADATA,
            ProductionStage.QC);

    public RealMediaProfile(int version, long channelConfigId, String language, String voiceId, String audioStyle,
            boolean subtitlesEnabled, String priceVersion, ExecutionMode executionMode, List<String> approvedSkus,
            ChannelMediaOptions.CreativeProfile creativeProfile, String contentStrategy, String contentStrategySha256,
            FrozenPrompts prompts, SupplierMode supplierMode) {
        this(version, channelConfigId, language, voiceId, audioStyle, subtitlesEnabled, priceVersion, executionMode,
                approvedSkus, creativeProfile, contentStrategy, contentStrategySha256, prompts, supplierMode, null);
    }

    /** Pipelines whose planning stages run through the user-run Worker exchange. */
    public static boolean workerPipeline(String pipeline) {
        return PIPELINE.equals(pipeline) || ATTEMPT_PIPELINE.equals(pipeline);
    }

    public RealMediaProfile {
        approvedSkus = List.copyOf(approvedSkus);
        creativeProfile = creativeProfile == null ? ChannelMediaOptions.CreativeProfile.DEFAULTS : creativeProfile;
        if (version != (animation == null ? 1 : 2) || channelConfigId <= 0 || language == null || language.isBlank()
                || voiceId == null || voiceId.isBlank() || audioStyle == null || audioStyle.isBlank()
                || priceVersion == null || priceVersion.isBlank() || executionMode == null) {
            throw new IllegalArgumentException("Invalid real media profile");
        }
        if ((contentStrategy == null) != (contentStrategySha256 == null)
                || (contentStrategySha256 != null && !contentStrategySha256.matches("[0-9a-f]{64}"))) {
            throw new IllegalArgumentException("A content strategy is frozen together with its SHA-256");
        }
    }

    public RealMediaProfile(int version, long channelConfigId, String language, String voiceId, String audioStyle,
            boolean subtitlesEnabled, String priceVersion, ExecutionMode executionMode, List<String> approvedSkus) {
        this(version, channelConfigId, language, voiceId, audioStyle, subtitlesEnabled, priceVersion, executionMode,
                approvedSkus, ChannelMediaOptions.CreativeProfile.DEFAULTS, null, null, null, null);
    }

    public RealMediaProfile(int version, long channelConfigId, String language, String voiceId, String audioStyle,
            boolean subtitlesEnabled, String priceVersion, ExecutionMode executionMode, List<String> approvedSkus,
            ChannelMediaOptions.CreativeProfile creativeProfile) {
        this(version, channelConfigId, language, voiceId, audioStyle, subtitlesEnabled, priceVersion, executionMode,
                approvedSkus, creativeProfile, null, null, null, null);
    }

    public static RealMediaProfile fromChannel(long configId, String language, String voiceId,
            String priceVersion, ExecutionMode mode, List<String> approvedSkus, ChannelMediaOptions options, SupplierMode supplierMode) {
        return new RealMediaProfile(1, configId, language, voiceId, options.audioStyle(), options.subtitlesEnabled(),
                priceVersion, mode, approvedSkus, options.creativeProfile(), options.contentStrategy(),
                options.contentStrategy() == null ? null
                        : com.aistudio.production.content.ContentStrategies.require(options.contentStrategy()).sha256(), null, java.util.Objects.requireNonNull(supplierMode));
    }

    /** Same profile with the prompts composed at request creation frozen into it. */
    public RealMediaProfile withPrompts(FrozenPrompts frozen) {
        return new RealMediaProfile(version, channelConfigId, language, voiceId, audioStyle, subtitlesEnabled,
                priceVersion, executionMode, approvedSkus, creativeProfile, contentStrategy, contentStrategySha256,
                java.util.Objects.requireNonNull(frozen), supplierMode, references, animation);
    }

    /** Same profile with the approved character references frozen into it (v2-media-3). */
    public RealMediaProfile withReferences(List<ProductionSpec.Reference> frozen) {
        return new RealMediaProfile(version, channelConfigId, language, voiceId, audioStyle, subtitlesEnabled,
                priceVersion, executionMode, approvedSkus, creativeProfile, contentStrategy, contentStrategySha256,
                prompts, supplierMode, List.copyOf(frozen), animation);
    }

    public static List<ProductionStage> order(String pipeline) {
        return PIPELINE.equals(pipeline) || ATTEMPT_PIPELINE.equals(pipeline) ? STAGES : List.of(ProductionStage.values());
    }
}
