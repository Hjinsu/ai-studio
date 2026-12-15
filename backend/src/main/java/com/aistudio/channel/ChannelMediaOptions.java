package com.aistudio.channel;

import java.util.Map;

/** Versioned channel configuration options. Legacy fixture profiles do not consume these values. */
public record ChannelMediaOptions(boolean subtitlesEnabled, String audioStyle, CreativeProfile creativeProfile,
        String contentStrategy) {
    /** Production language and format a fixed content strategy requires (V2-05A fix A-H01, A-M02). */
    public record StrategyRule(String language, String contentType) {}

    /** Fixed content strategies that exist as bundled resources. A channel without one keeps the base prompts. */
    public static final Map<String, StrategyRule> STRATEGY_RULES = Map.of("ifnova", new StrategyRule("en-US", "SHORTS"));
    public static final java.util.Set<String> CONTENT_STRATEGIES = STRATEGY_RULES.keySet();

    /**
     * Server-side check that a channel bound to a strategy uses the strategy's language and Shorts format. Called
     * when a channel or configuration is saved and again before a request is created, so a UI-only setting is never
     * trusted. Channels without a strategy are not affected.
     */
    public static void requireCompatible(Map<String, Object> providerOptions, String language, String contentType) {
        ChannelPrompts.from(providerOptions);
        var animation = AnimationProfile.from(providerOptions);
        if (animation != null && !animation.contentType().equals(contentType)) {
            throw new IllegalArgumentException("Animation requires the configured content type");
        }
        String strategy = from(providerOptions).contentStrategy();
        if (strategy == null) {
            return;
        }
        StrategyRule rule = STRATEGY_RULES.get(strategy);
        if (!rule.language().equals(language)) {
            throw new IllegalArgumentException("contentStrategy " + strategy + " requires channel language "
                    + rule.language());
        }
        if (contentType != null && !rule.contentType().equalsIgnoreCase(contentType)) {
            throw new IllegalArgumentException("contentStrategy " + strategy + " requires " + rule.contentType());
        }
    }

    public ChannelMediaOptions {
        if (contentStrategy != null && !CONTENT_STRATEGIES.contains(contentStrategy)) {
            throw new IllegalArgumentException("Unknown contentStrategy");
        }
    }

    public ChannelMediaOptions(boolean subtitlesEnabled, String audioStyle, CreativeProfile creativeProfile) {
        this(subtitlesEnabled, audioStyle, creativeProfile, null);
    }

    public record CreativeProfile(String humorStyle, int humorIntensity, String narrationTone,
            String storytellingStyle, String editingPace, String visualStyle, String musicStyle) {
        public static final CreativeProfile DEFAULTS = new CreativeProfile(
                "DRY_AND_SITUATIONAL", 3, "DEADPAN", "SITUATIONAL", "DYNAMIC", "CINEMATIC_COMEDY",
                "CINEMATIC_COMEDY");

        public CreativeProfile {
            for (String value : new String[] {humorStyle, narrationTone, storytellingStyle, editingPace,
                    visualStyle, musicStyle}) {
                if (value == null || value.isBlank() || value.length() > 120) {
                    throw new IllegalArgumentException("Invalid creative profile text");
                }
            }
            if (humorIntensity < 1 || humorIntensity > 5) {
                throw new IllegalArgumentException("humorIntensity must be between 1 and 5");
            }
        }
    }

    static final String KEY = "realMedia";
    private static final ChannelMediaOptions DEFAULTS = new ChannelMediaOptions(
            false, "CINEMATIC_COMEDY", CreativeProfile.DEFAULTS);

    public static ChannelMediaOptions from(Map<String, Object> providerOptions) {
        if (providerOptions == null || !providerOptions.containsKey(KEY)) {
            return DEFAULTS;
        }
        if (!(providerOptions.get(KEY) instanceof Map<?, ?> media)) {
            throw new IllegalArgumentException("realMedia must be an object");
        }
        Object subtitles = media.containsKey("subtitlesEnabled") ? media.get("subtitlesEnabled") : Boolean.FALSE;
        Object audio = media.containsKey("audioStyle") ? media.get("audioStyle") : DEFAULTS.audioStyle();
        if (!(subtitles instanceof Boolean enabled) || !(audio instanceof String style) || style.isBlank()
                || style.length() > 120) {
            throw new IllegalArgumentException("Invalid subtitlesEnabled or audioStyle");
        }
        CreativeProfile defaults = CreativeProfile.DEFAULTS;
        Object intensity = option(media, "humorIntensity", defaults.humorIntensity());
        if (!(intensity instanceof Integer level)) {
            throw new IllegalArgumentException("humorIntensity must be an integer");
        }
        return new ChannelMediaOptions(enabled, style, new CreativeProfile(
                text(media, "humorStyle", defaults.humorStyle()), level,
                text(media, "narrationTone", defaults.narrationTone()),
                text(media, "storytellingStyle", defaults.storytellingStyle()),
                text(media, "editingPace", defaults.editingPace()),
                text(media, "visualStyle", defaults.visualStyle()),
                text(media, "musicStyle", defaults.musicStyle())), strategy(media));
    }

    private static String strategy(Map<?, ?> media) {
        Object value = media.get("contentStrategy");
        if (value == null) {
            return null;
        }
        if (!(value instanceof String id) || !CONTENT_STRATEGIES.contains(id)) {
            throw new IllegalArgumentException("contentStrategy must be one of " + CONTENT_STRATEGIES);
        }
        return id;
    }

    private static String text(Map<?, ?> media, String key, String fallback) {
        if (option(media, key, fallback) instanceof String value) {
            return value;
        }
        throw new IllegalArgumentException(key + " must be a string");
    }

    private static Object option(Map<?, ?> media, String key, Object fallback) {
        return media.containsKey(key) ? media.get(key) : fallback;
    }
}
