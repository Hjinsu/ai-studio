package com.aistudio.channel;

import java.util.Map;

/** Versioned channel configuration options. Legacy fixture profiles do not consume these values. */
public record ChannelMediaOptions(boolean subtitlesEnabled, String audioStyle, CreativeProfile creativeProfile) {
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
                text(media, "musicStyle", defaults.musicStyle())));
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
