package com.aistudio.localworker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * 2026-12-10: the one JSON object of an AI answer is found by a JSON-aware scan, whatever surrounds it; nothing is
 * repaired and anything ambiguous is refused.
 */
class AiJsonTest {
    private static final String OBJECT = "{\"angle\":\"a\",\"claims\":[{\"id\":\"C1\",\"text\":\"t\"}]}";

    @Test
    void plainJsonCodeBlocksAndSentencesAroundOneObjectAllGiveThatObject() {
        assertThat(AiJson.object(OBJECT)).isEqualTo(OBJECT);
        assertThat(AiJson.object("```json\n" + OBJECT + "\n```")).isEqualTo(OBJECT);
        assertThat(AiJson.object("```\n" + OBJECT + "\n```\n")).isEqualTo(OBJECT);
        assertThat(AiJson.object("Here is the research:\n```json\n" + OBJECT + "\n```\nIt follows the contract."))
                .isEqualTo(OBJECT);
        assertThat(AiJson.object("Result: " + OBJECT + " (done)")).isEqualTo(OBJECT);
    }

    @Test
    void backticksBracesAndQuotesInsideStringsAreText() {
        String tricky = "{\"excerpt\":\"use ```json fences``` and `ticks`, braces { } [ and \\\"quotes\\\"\",\"n\":1}";
        assertThat(AiJson.object("```json\n" + tricky + "\n```")).isEqualTo(tricky);
        // request #11, second run: a fenced answer the earlier single-wrapper rule could not read
        assertThat(AiJson.object("```json\n" + tricky + "\n```\n")).isEqualTo(tricky);
    }

    @Test
    void theObjectIsReturnedAsCanonicalJsonWithoutChangingAValue() {
        assertThat(AiJson.object("{\n  \"b\": [2, 1],\n  \"a\": {\"y\": null, \"x\": \"v\"}\n}"))
                .isEqualTo("{\"a\":{\"x\":\"v\",\"y\":null},\"b\":[2,1]}");
        // a decimal is not canonical JSON: the exact text is kept for the server to judge
        assertThat(AiJson.object("```json\n{\"gain\": 0.5}\n```")).isEqualTo("{\"gain\": 0.5}");
    }

    @Test
    void severalObjectsOrCodeBlocksAreAmbiguousAndRefused() {
        assertThatThrownBy(() -> AiJson.object("```json\n{\"a\":1}\n```\n```json\n{\"b\":2}\n```"))
                .isInstanceOf(AiJson.Unusable.class).hasMessageContaining("ambiguous");
        assertThatThrownBy(() -> AiJson.object("Draft: {\"a\":1} Final: {\"a\":2}"))
                .isInstanceOf(AiJson.Unusable.class).hasMessageContaining("2 JSON objects");
        assertThatThrownBy(() -> AiJson.object("{\"a\":1}{\"a\":1}")).isInstanceOf(AiJson.Unusable.class);
    }

    @Test
    void brokenOrMissingJsonIsNeverRepaired() {
        assertThatThrownBy(() -> AiJson.object("```json\n{\"a\":1,\"b\":[1,2}\n```"))
                .isInstanceOf(AiJson.Unusable.class).hasMessageContaining("no complete JSON object");
        assertThatThrownBy(() -> AiJson.object("{\"a\":1")).isInstanceOf(AiJson.Unusable.class);
        assertThatThrownBy(() -> AiJson.object("{'a':1}")).isInstanceOf(AiJson.Unusable.class);
        assertThatThrownBy(() -> AiJson.object("{\"a\":1,\"a\":2}")).isInstanceOf(AiJson.Unusable.class);
        assertThatThrownBy(() -> AiJson.object("I could not complete the task.")).isInstanceOf(AiJson.Unusable.class);
        assertThatThrownBy(() -> AiJson.object("[{\"a\":1}]")).isInstanceOf(AiJson.Unusable.class);
        assertThatThrownBy(() -> AiJson.object("")).isInstanceOf(AiJson.Unusable.class);
        assertThatThrownBy(() -> AiJson.object("```json\n{}\n```")).isInstanceOf(AiJson.Unusable.class)
                .hasMessageContaining("empty");
    }

    /** Request #11, first run: tool-call text instead of an answer, with one JSON object among the calls. */
    @Test
    void toolCallTextIsNotAnAnswerEvenWithOneObjectInside() {
        String calls = "\n<invoke name=\"Bash\">\n<parameter name=\"command\">ls -la</parameter>\n</invoke>\n\n"
                + "<invoke name=\"Write\">\n<parameter name=\"file_path\">requestScript\\40-1-4.json</parameter>\n"
                + "<parameter name=\"content\">{\"draft\":true}</parameter>\n</invoke>";
        assertThatThrownBy(() -> AiJson.object(calls)).isInstanceOf(AiJson.Unusable.class)
                .hasMessageContaining("tool-call");
        assertThatThrownBy(() -> AiJson.object("<invoke name=\"Write\"><parameter name=\"content\">{}</parameter>"))
                .isInstanceOf(AiJson.Unusable.class);
    }

    /** Request #11 SCENES: a mismatched bracket inside the object; the refusal names the syntax error, not an array. */
    @Test
    void aSyntaxErrorInsideTheObjectIsReportedAsSuch() {
        // as in the answer: the first scene list reads, a later bracket breaks the outer object
        String broken = "{\"dynamicPlan\":[{\"id\":\"s1\"}],\"spec\":{\"scenes\":[{\"id\":\"s1\"}]]}";
        assertThatThrownBy(() -> AiJson.object(broken)).isInstanceOf(AiJson.Unusable.class)
                .hasMessageContaining("syntax error");
        assertThatThrownBy(() -> AiJson.object("[{\"a\":1}]")).isInstanceOf(AiJson.Unusable.class)
                .hasMessageContaining("JSON array");
        assertThatThrownBy(() -> AiJson.object("Fields {see below}: [{\"a\":1}]")).isInstanceOf(AiJson.Unusable.class)
                .hasMessageContaining("JSON array");
    }

    @Test
    void nestedObjectsAreOneResult() {
        String nested = "{\"a\":{\"b\":{\"c\":[{\"d\":1}]}}}";
        assertThat(AiJson.objects("x " + nested + " y")).hasSize(1);
        assertThat(AiJson.object("x " + nested + " y")).isEqualTo(nested);
        // a stray brace in the sentence before the object does not hide it
        assertThat(AiJson.object("Fields {see below}:\n" + nested)).isEqualTo(nested);
    }
}
