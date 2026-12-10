package com.aistudio.localworker;

import java.util.ArrayList;
import java.util.List;

import com.aistudio.content.command.CanonicalJson;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one JSON object an AI answer carries (2026-12-10, user-approved): plain JSON, JSON inside a Markdown code block
 * and JSON between explanatory sentences are read the same way, by finding every complete top-level JSON object with
 * a JSON-aware scan and a strict parse. Backticks inside JSON strings are ordinary characters. Nothing is repaired or
 * filled in: no object, more than one object, an empty object, a duplicate key, or tool-call text around the object
 * is refused. The object is returned as canonical JSON (keys in code point order, no whitespace) when it has only the
 * values canonical JSON allows, otherwise as the exact text the AI wrote; the server checks it either way.
 */
final class AiJson {
    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    /** Tool-call markup a CLI run without tools may print instead of an answer (request #11, 2026-12-10). */
    private static final java.util.regex.Pattern TOOL_CALL = java.util.regex.Pattern.compile(
            "<\\s*/?\\s*(invoke|parameter|function_calls|antml:invoke|antml:parameter)\\b");

    private AiJson() {}

    /** Why an answer carries no usable object; the message names the reason, never the answer's text. */
    static final class Unusable extends IllegalArgumentException {
        Unusable(String reason) {
            super(reason);
        }
    }

    /** The answer's one JSON object, canonical where possible. */
    static String object(String answer) {
        if (answer == null || answer.isBlank()) {
            throw new Unusable("The answer is empty");
        }
        List<int[]> found = objects(answer);
        if (found.isEmpty()) {
            throw new Unusable("The answer has no complete JSON object");
        }
        if (found.size() > 1) {
            throw new Unusable("The answer has " + found.size() + " JSON objects; which one is the result is ambiguous");
        }
        int start = found.getFirst()[0];
        int end = found.getFirst()[1];
        String outside = answer.substring(0, start) + answer.substring(end);
        if (TOOL_CALL.matcher(outside).find()) {
            throw new Unusable("The answer is tool-call text, not a result");
        }
        String text = answer.substring(start, end);
        JsonNode node = STRICT.readTree(text);
        if (node.isEmpty()) {
            throw new Unusable("The answer's JSON object is empty");
        }
        try {
            return CanonicalJson.write(STRICT.readValue(text, Object.class));
        } catch (RuntimeException notCanonicalizable) {
            return text; // e.g. a decimal number: kept as written for the server to judge
        }
    }

    /** Start and end (exclusive) of every complete top-level JSON object in the text, in order. */
    static List<int[]> objects(String text) {
        List<int[]> found = new ArrayList<>();
        int i = 0;
        int unreadableUntil = -1; // end of the text an object that does not parse spans (diagnostics only)
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c != '{' && c != '[') {
                i++;
                continue;
            }
            int end = close(text, i);
            String candidate = end > 0 ? text.substring(i, end) : null;
            if (candidate != null && c == '{' && parses(candidate, true)) {
                found.add(new int[] {i, end});
                i = end;
            } else if (candidate != null && c == '[' && candidate.indexOf('{') >= 0 && parses(candidate, false)) {
                // objects inside a JSON array are its elements, never the answer's one result object
                throw new Unusable(i < unreadableUntil
                        ? "The answer's JSON object has a syntax error and cannot be read"
                        : "The answer is a JSON array, not one object");
            } else {
                if (c == '{') {
                    unreadableUntil = Math.max(unreadableUntil, end > 0 ? end : text.length());
                }
                i++;
            }
        }
        return found;
    }

    /** The index after the brace that closes the one at {@code open}, reading JSON strings and escapes; -1 if none. */
    private static int close(String text, int open) {
        int depth = 0;
        boolean string = false;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (string) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    string = false;
                }
            } else if (c == '"') {
                string = true;
            } else if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
                if (depth == 0) {
                    return i + 1;
                }
                if (depth < 0) {
                    return -1;
                }
            }
        }
        return -1;
    }

    private static boolean parses(String candidate, boolean object) {
        try {
            JsonNode node = STRICT.readTree(candidate);
            return object ? node.isObject() : node.isArray();
        } catch (RuntimeException invalid) {
            return false;
        }
    }
}
