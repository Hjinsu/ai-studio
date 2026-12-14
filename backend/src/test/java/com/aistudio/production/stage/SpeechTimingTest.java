package com.aistudio.production.stage;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.aistudio.production.contract.ProductionPlanning.Segment;

class SpeechTimingTest {
    @Test
    void wordsAndPausesAreCounted() {
        assertThat(SpeechTiming.estimateMs("")).isZero();
        assertThat(SpeechTiming.estimateMs((String) null)).isZero();
        assertThat(SpeechTiming.estimateMs("Light bends")).isEqualTo(2 * SpeechTiming.WORD_MS);
        assertThat(SpeechTiming.estimateMs("Light bends.")).isEqualTo(2 * SpeechTiming.WORD_MS + SpeechTiming.SENTENCE_MS);
        assertThat(SpeechTiming.estimateMs("Light, bends?"))
                .isEqualTo(2 * SpeechTiming.WORD_MS + SpeechTiming.COMMA_MS + SpeechTiming.SENTENCE_MS);
    }

    @Test
    void numbersAndAcronymsAreExpandedToSpokenWords() {
        // "243" reads as "two hundred forty three"; "1,400" as "one thousand four hundred"
        assertThat(SpeechTiming.spokenWords("243")).isEqualTo(3);
        assertThat(SpeechTiming.spokenWords("1,400")).isEqualTo(4);
        assertThat(SpeechTiming.spokenWords("1.4")).isEqualTo(3);
        assertThat(SpeechTiming.spokenWords("NASA")).isEqualTo(2);
        assertThat(SpeechTiming.spokenWords("sky")).isEqualTo(1);
        // the decimal point and thousands separator are not pauses
        assertThat(SpeechTiming.estimateMs("About 1.4 suns")).isEqualTo(5 * SpeechTiming.WORD_MS);
        assertThat(SpeechTiming.estimateMs("About 1,400 suns")).isEqualTo(6 * SpeechTiming.WORD_MS);
    }

    @Test
    void pauseTagsAreSilenceCountedOnceAndNeverWords() {
        int sentence = 2 * SpeechTiming.WORD_MS + SpeechTiming.SENTENCE_MS; // "Light bends." / "It hangs."
        assertThat(SpeechTiming.estimateMs("Light bends. <short pause> It hangs."))
                .isEqualTo(2 * sentence + SpeechTiming.SHORT_PAUSE_MS);
        assertThat(SpeechTiming.estimateMs("Light bends. <long pause> It hangs."))
                .isEqualTo(2 * sentence + SpeechTiming.LONG_PAUSE_MS);
        assertThat(SpeechTiming.estimateMs("<short pause>")).isEqualTo(SpeechTiming.SHORT_PAUSE_MS);
        assertThat(SpeechTiming.SHORT_PAUSE_MS).isEqualTo(150);
        assertThat(SpeechTiming.LONG_PAUSE_MS).isEqualTo(350);
        // only the two contract tags are silence; other words in angle brackets stay speech
        assertThat(SpeechTiming.estimateMs("<loud pause>")).isEqualTo(2 * SpeechTiming.WORD_MS);
    }

    /** The script of request #8 (2026-12-09) that a person could not approve: its declared length now matches. */
    @Test
    void theHeldRequest8ScriptPassesTheUnchangedLengthChecks() {
        var segments = List.of(
                new Segment("s1", "Imagine water that won't leave the cup.", List.of()),
                new Segment("s2", "What if only its surface got many times stronger? NOVA might tip the cup over bread "
                        + "dough. <short pause> The water could bulge and hang.", List.of()),
                new Segment("s3", "NOVA could tilt harder. <long pause> It might drop as one ball, missing the bowl.",
                        List.of()),
                new Segment("s4", "NOVA might poke it. <short pause> It would spring back. In soft gels, surface tension "
                        + "helps resist squashing.", List.of()),
                new Segment("s5", "NOVA might scoop it up. <short pause> It would roll off the skin and bump the soap. "
                        + "<short pause> Water's angle on a surface is tied to surface tension.", List.of()),
                new Segment("s6", "NOVA might roll it into the bowl. Imagine flour couldn't soak it up, either.",
                        List.of()),
                new Segment("s7", "Imagine soap could make the surface normal again. NOVA might lean close and squeeze "
                        + "the bottle hard.", List.of()),
                new Segment("s8", "It could burst over the dough and NOVA. <long pause> The dough would finally get its "
                        + "water. <short pause> It would get the soap, too.", List.of()));
        int estimate = SpeechTiming.estimateMs(segments);
        int declared = 57_000;

        assertThat(Math.abs(declared - estimate)).isLessThanOrEqualTo((int) (estimate * ScriptReview.ESTIMATE_TOLERANCE));
        assertThat(com.aistudio.production.contract.ProductionPlanning.timing(estimate))
                .isNotEqualTo(com.aistudio.production.contract.ProductionPlanning.Timing.UNSUITABLE);
    }

    @Test
    void segmentsAreSummedInOrder() {
        var segments = List.of(new Segment("a", "One two.", List.of()), new Segment("b", "Three four.", List.of()));
        assertThat(SpeechTiming.estimateMs(segments))
                .isEqualTo(SpeechTiming.estimateMs("One two.") + SpeechTiming.estimateMs("Three four."));
    }
}
