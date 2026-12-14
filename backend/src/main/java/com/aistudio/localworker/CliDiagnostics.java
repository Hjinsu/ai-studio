package com.aistudio.localworker;

import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One diagnostic line for a failed CLI run, written to the Worker's standard error (the app log). It names the exit
 * code, the CLI's result type and the parse error, and quotes a bounded, redacted part of the output so a failure can
 * be explained without re-running the CLI. The Worker's result to the server does not change.
 */
final class CliDiagnostics {
    static final int HEAD = 600;
    static final int TAIL = 300;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Anything that could be a credential: key-like prefixes, bearer values and long opaque tokens. */
    private static final Pattern SECRET = Pattern.compile(
            "(?i)(sk-[a-z0-9_-]{6,}|bearer\\s+\\S+|(api[_-]?key|token|secret|password|authorization)\\s*[\"':=]+\\s*\"?[^\\s\",}]+"
                    + "|[A-Za-z0-9+/_=-]{40,})");

    private CliDiagnostics() {}

    /** A CLI that ended with a non-zero exit code. */
    static void exit(int code, String stdout) {
        System.err.println("LOCAL_WORKER_CLI_FAILED exitCode=" + code + " " + describe(stdout));
    }

    /** A CLI that ended normally but whose answer the Worker could not read. */
    static void unreadable(String engine, String stdout, RuntimeException error) {
        System.err.println("LOCAL_WORKER_CLI_FAILED engine=" + engine + " parseError=\""
                + quote(error.getClass().getSimpleName() + ": " + error.getMessage(), 300) + "\" " + describe(stdout));
    }

    static String describe(String stdout) {
        if (stdout == null || stdout.isEmpty()) {
            return "output=empty";
        }
        JsonNode result = null;
        try {
            JsonNode node = JSON.readTree(stdout);
            if (node.isObject() && node.has("type")) {
                result = node;
            }
        } catch (RuntimeException notOneJsonValue) {
            // Codex writes JSON lines; anything else is quoted as text below
        }
        if (result == null) {
            return "outputChars=" + stdout.length() + " output=\"" + excerpt(stdout) + "\"";
        }
        String text = result.path("result").asString("");
        return "type=" + result.path("type").asString("") + " subtype=" + result.path("subtype").asString("")
                + " isError=" + result.path("is_error").asString("") + " stopReason="
                + result.path("stop_reason").asString("") + " numTurns=" + result.path("num_turns").asString("")
                + " structured=" + result.path("structured_output").isObject() + " resultChars=" + text.length()
                + " result=\"" + excerpt(text) + "\"";
    }

    static String excerpt(String text) {
        if (text.length() <= HEAD + TAIL) {
            return quote(text, HEAD + TAIL);
        }
        return quote(text.substring(0, HEAD), HEAD) + " ... " + quote(text.substring(text.length() - TAIL), TAIL);
    }

    private static String quote(String text, int max) {
        String bounded = text.length() > max ? text.substring(0, max) : text;
        return SECRET.matcher(bounded).replaceAll("[REDACTED]").replace("\\", "\\\\").replace("\r", "\\r")
                .replace("\n", "\\n").replace("\"", "\\\"");
    }
}
