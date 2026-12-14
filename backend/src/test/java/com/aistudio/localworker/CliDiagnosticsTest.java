package com.aistudio.localworker;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CliDiagnosticsTest {
    @Test
    void summarizesAClaudeResultWithoutItsMetadata() {
        String line = CliDiagnostics.describe("""
                {"type":"result","subtype":"success","is_error":false,"num_turns":1,"stop_reason":"end_turn",
                 "session_id":"5b1c0e0e-aaaa-bbbb-cccc-000000000000","result":"Here is the JSON:\\n```json\\n{}\\n```"}
                """);

        assertThat(line).contains("type=result", "subtype=success", "isError=false", "stopReason=end_turn",
                "numTurns=1", "structured=false", "resultChars=").contains("Here is the JSON:\\n```json")
                .doesNotContain("session_id");
    }

    @Test
    void quotesNonJsonOutputBoundedAndOnOneLine() {
        String line = CliDiagnostics.describe("x".repeat(5000) + "\nend");

        assertThat(line).startsWith("outputChars=5004 output=\"").contains(" ... ").endsWith("\\nend\"")
                .doesNotContain("\n");
        assertThat(line.length()).isLessThan(CliDiagnostics.HEAD + CliDiagnostics.TAIL + 100);
    }

    @Test
    void redactsCredentialShapedText() {
        String line = CliDiagnostics.describe("Invalid key sk-ant-api03-abcdefgh token=abc123 Bearer qwerty "
                + "A".repeat(48));

        assertThat(line).doesNotContain("sk-ant", "abc123", "qwerty", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA")
                .contains("[REDACTED]");
    }

    @Test
    void reportsAnEmptyOutput() {
        assertThat(CliDiagnostics.describe("")).isEqualTo("output=empty");
        assertThat(CliDiagnostics.describe(null)).isEqualTo("output=empty");
    }
}
