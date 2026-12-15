package com.aistudio.channel;

import java.util.List;
import java.util.Map;

import com.aistudio.production.media.provider.ProviderInputs;

/** Immutable settings of an action-based request. No implicit provider fallback. */
public record AnimationProfile(String mode, String contentType, int width, int height, int fps, int bucketMarginFrames,
        String imageModel, String videoModel, List<String> alternatives, Character character, Prompts channel) {
    public record Character(String id, String name, String version, String prompt) {}
    public record Prompts(String common, String image, String video, String edit, String audio, String vision) {}

    public AnimationProfile {
        if (!"PANTOMIME".equals(mode) || !"SHORTS".equals(contentType) || fps != 30
                || !(width == 1280 && height == 720 || width == 1920 && height == 1080)
                || !(ProviderInputs.KLEIN_TEXT.equals(imageModel) || ProviderInputs.KLEIN_EDIT.equals(imageModel))
                || !ProviderInputs.LONGCAT.equals(videoModel) || alternatives == null || !alternatives.isEmpty()
                || bucketMarginFrames < 0 || bucketMarginFrames >= 30
                || character == null || character.id() == null || character.id().isBlank() || channel == null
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
            if (!(options.get("animation") instanceof Map<?, ?> settings)) {
                throw new IllegalArgumentException();
            }
            var source = new java.util.LinkedHashMap<Object, Object>(settings);
            source.put("bucketMarginFrames", 0); // only the server chooses the margin at request creation
            var profile = Mapper.JSON.convertValue(source, AnimationProfile.class);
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

    public AnimationProfile withMargin(int margin) {
        return new AnimationProfile(mode, contentType, width, height, fps, margin, imageModel, videoModel,
                alternatives, character, channel);
    }

    public boolean matches(String id, String version) {
        return character.id().equals(id) && character.version().equals(version);
    }

    public String prompt(com.aistudio.production.contract.ProductionSpec.Shot shot, boolean image) {
        boolean visible = shot.characters().stream().anyMatch(c -> matches(c.characterId(), c.version()));
        return direction(image ? channel.image() : channel.video(), visible,
                image ? shot.imagePrompt() : shot.videoPrompt());
    }

    public String direction(String stage, boolean characterVisible, String shot) {
        return channel.common() + "\n" + stage + "\n"
                + (characterVisible ? character.prompt() + "\n" : "") + shot;
    }
}
