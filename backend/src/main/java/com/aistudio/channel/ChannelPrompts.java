package com.aistudio.channel;

import java.util.EnumMap;
import java.util.Map;

import com.aistudio.production.contract.ProductionStage;

/** Editorial preferences in a versioned channel configuration. System and output contracts remain mandatory. */
public record ChannelPrompts(String common, Map<ProductionStage, Stage> stages) {
    public record Stage(String mode, String text) {}

    public static ChannelPrompts from(Map<String, Object> options) {
        Object configured = options == null ? null : options.get("channelPrompts");
        if (configured == null) {
            return new ChannelPrompts("", Map.of());
        }
        if (!(configured instanceof Map<?, ?> prompts)) {
            throw new IllegalArgumentException("channelPrompts must be an object");
        }
        String common = prompts.containsKey("common") ? text(prompts.get("common")) : "";
        var stages = new EnumMap<ProductionStage, Stage>(ProductionStage.class);
        if (prompts.containsKey("stages")) {
            if (!(prompts.get("stages") instanceof Map<?, ?> entries)) {
                throw new IllegalArgumentException("channelPrompts.stages must be an object");
            }
            for (var entry : entries.entrySet()) {
                var stage = switch (String.valueOf(entry.getKey())) {
                    case "DISCOVER" -> ProductionStage.DISCOVER;
                    case "RESEARCH" -> ProductionStage.RESEARCH;
                    case "SCRIPT" -> ProductionStage.SCRIPT;
                    case "SCENES" -> ProductionStage.SCENES;
                    default -> throw new IllegalArgumentException("Unsupported channel prompt stage");
                };
                if (!(entry.getValue() instanceof Map<?, ?> value)
                        || !(value.get("mode") instanceof String mode)
                        || !("APPEND".equals(mode) || "OVERRIDE".equals(mode))) {
                    throw new IllegalArgumentException("Channel prompt mode must be APPEND or OVERRIDE");
                }
                String instruction = text(value.get("text"));
                if (!instruction.isBlank()) {
                    stages.put(stage, new Stage(mode, instruction));
                }
            }
        }
        return new ChannelPrompts(common, Map.copyOf(stages));
    }

    private static String text(Object value) {
        if (!(value instanceof String text) || text.length() > 4000) {
            throw new IllegalArgumentException("Channel prompt text must be at most 4000 characters");
        }
        return text.strip();
    }
}
