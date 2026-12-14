package com.aistudio.production.contract;

import java.util.Map;
import java.util.Objects;

import com.aistudio.content.command.CanonicalJson;

/**
 * Prompt text frozen into a real-media request profile when the request is created (V2-05A fix A-H02). It holds the
 * final composed instruction of every user-run Worker stage (common rules, master prompt, stage strategies, channel
 * creative data, schema and directing rules, review rules) with its version and SHA-256, the Worker output schema
 * version it was written for, and the TTS speech styles. Later deployments never change a running request's prompts:
 * the request uses these bytes, or waits when it cannot. The profile hash covers this record.
 */
public record FrozenPrompts(int schema, String outputSchema, Map<ProductionStage, Prompt> worker,
        String narrationStyle, String narrationHookStyle,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        com.aistudio.production.content.ExpertPrompts.Selection expertPrompts,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        String planningAvailableKrw) {
    public static final int SCHEMA = 1;

    public record Prompt(String version, String sha256, String text) {
        public Prompt {
            if (version == null || version.isBlank() || text == null || text.isBlank() || sha256 == null
                    || !sha256.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Invalid frozen prompt");
            }
        }

        public boolean intact() {
            return sha256.equals(CanonicalJson.sha256Hex(text));
        }
    }

    /** Whether this app can use the snapshot's bytes. Any other format waits; it is never reinterpreted. */
    public static boolean supported(FrozenPrompts prompts) {
        return prompts != null && prompts.schema() == SCHEMA;
    }

    public FrozenPrompts(int schema, String outputSchema, Map<ProductionStage, Prompt> worker,
            String narrationStyle, String narrationHookStyle) {
        this(schema, outputSchema, worker, narrationStyle, narrationHookStyle, null);
    }

    public FrozenPrompts(int schema, String outputSchema, Map<ProductionStage, Prompt> worker,
            String narrationStyle, String narrationHookStyle,
            com.aistudio.production.content.ExpertPrompts.Selection expertPrompts) {
        this(schema, outputSchema, worker, narrationStyle, narrationHookStyle, expertPrompts, null);
    }

    public FrozenPrompts {
        Objects.requireNonNull(outputSchema);
        worker = worker == null ? Map.of() : Map.copyOf(worker);
        if (narrationStyle == null || narrationStyle.isBlank() || narrationHookStyle == null
                || narrationHookStyle.isBlank()) {
            throw new IllegalArgumentException("Frozen narration styles are required");
        }
    }
}
