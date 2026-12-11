package com.aistudio.production.stage;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.aistudio.production.content.ExpertPrompts;

/**
 * 2026-12-10 (V6): the hedge words the version 6 script contract tells the author and reviewer to use are exactly the
 * ones the server check accepts, and the contraction the contract warns about is the one the server refuses.
 */
class ScriptContractHedgeAlignmentTest {
    private static final Pattern LINE = Pattern.compile("문장 첫머리의 (.+?) 또는 문장 안의 (.+?)[.] couldn't");

    private static boolean hedged(String sentence) {
        return Statements.sentences(sentence).getFirst().hedged();
    }

    @Test
    void everyHedgeTheContractNamesIsAcceptedByTheServer() {
        String contract = ExpertPrompts.text(ExpertPrompts.forVersion(ExpertPrompts.VERSION_6), "script-contract");
        var line = LINE.matcher(contract);
        assertThat(line.find()).as("the hedge list in script-contract").isTrue();
        List<String> openers = List.of(line.group(1).split(", | 또는 "));
        assertThat(openers).containsExactly("imagine", "picture", "suppose", "pretend", "what if");
        for (String opener : openers) {
            assertThat(hedged(opener + " the Moon is gone.")).as(opener).isTrue();
        }
        List<String> inside = new ArrayList<>();
        for (String word : line.group(2).split(", ")) {
            if (word.endsWith("(s)")) {
                String stem = word.substring(0, word.length() - 3);
                inside.add(stem);
                inside.add(stem + "s");
            } else {
                inside.add(word);
            }
        }
        assertThat(inside).hasSize(23);
        for (String word : inside) {
            assertThat(hedged("The tide " + word + " rise.")).as(word).isTrue();
        }
        assertThat(hedged("The tide couldn't rise.")).isFalse();
        assertThat(hedged("The tide wouldn't rise.")).isFalse();
        assertThat(hedged("The tide could not rise.")).isTrue();
        assertThat(hedged("The tide rose.")).isFalse();
    }
}
