package com.aistudio.channel;

import java.util.List;
import java.util.Map;

import com.aistudio.production.media.provider.ProviderInputs;

/** Immutable settings of an action-based request. No implicit provider fallback. */
public record AnimationProfile(String mode, String contentType, int width, int height, int fps,
        String imageModel, String videoModel, List<String> alternatives, Character character, Prompts channel) {
    public record Character(String name, String version, String prompt) {}
    public record Prompts(String common, String image, String video, String edit, String audio, String vision) {}

    public AnimationProfile {
        if (!"PANTOMIME".equals(mode) || !"SHORTS".equals(contentType) || fps != 30
                || !(width == 1280 && height == 720 || width == 1920 && height == 1080)
                || !(ProviderInputs.KLEIN_TEXT.equals(imageModel) || ProviderInputs.KLEIN_EDIT.equals(imageModel))
                || !ProviderInputs.LONGCAT.equals(videoModel) || alternatives == null || !alternatives.isEmpty()
                || character == null || channel == null
                || java.util.stream.Stream.of(character.name(), character.version(), character.prompt(),
                        channel.common(), channel.image(), channel.video(), channel.edit(), channel.audio(),
                        channel.vision()).anyMatch(s -> s == null || s.isBlank())) {
            throw new IllegalArgumentException("Invalid pantomime configuration");
        }
        alternatives = List.copyOf(alternatives);
    }

    public static AnimationProfile from(Map<String, Object> options) {
        if (options == null || !options.containsKey("animation")) {
            return null;
        }
        try {
            var profile = Mapper.JSON.convertValue(options.get("animation"), AnimationProfile.class);
            if (profile == null || ChannelMediaOptions.from(options).subtitlesEnabled()) {
                throw new IllegalArgumentException();
            }
            return profile;
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Check animation settings and disable subtitles");
        }
    }

    private static final class Mapper {
        static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder()
                .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }

    public String prompt(com.aistudio.production.contract.ProductionSpec.Shot shot, boolean image) {
        return direction(image ? channel.image() : channel.video(), !shot.characters().isEmpty(),
                image ? shot.imagePrompt() : shot.videoPrompt());
    }

    public String direction(String stage, boolean characterVisible, String shot) {
        return channel.common() + "\n" + stage + "\n"
                + (characterVisible ? character.prompt() + "\n" : "") + shot;
    }
}
