package com.aistudio.production.worker;

import java.util.List;

import com.aistudio.production.contract.ProductionPlanning.ResultRef;
import com.aistudio.production.contract.ProductionPlanning.ScenesInput;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionPlanning.Segment;
import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.stage.SpeechTiming;
import org.junit.jupiter.api.Test;

import static com.aistudio.production.contract.ProductionStage.SCRIPT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkerScenesAnswerTest {
    private static final String HASH = "a".repeat(64);
    private static final List<Segment> SEGMENTS = List.of(
            new Segment("hook", "What if Earth stopped?", List.of()),
            new Segment("answer", "The air would keep moving.", List.of()));
    private static final ScenesInput INPUT = new ScenesInput(null, null, new ResultRef(null, SCRIPT, HASH, 1L),
            new Script("en", SEGMENTS, List.of("hook"), SpeechTiming.estimateMs(SEGMENTS) + 300,
                    SpeechTiming.RULE_VERSION, null));
    private static final String ANSWER = """
            {
              "visualStyle":"illustrated", "mood":null, "pauses":[], "subtitleEmphasis":[], "riskNotes":[],
              "thumbnail":{"shotNumber":1,"expression":"surprise","words":[]},
              "scenes":[{
                "segmentIds":["hook","answer"], "purpose":"Introduce the scenario",
                "visualDescription":"The planet and its atmosphere", "direction":"Pan across the horizon",
                "transition":null, "media":"IMAGE_TO_VIDEO", "alternatives":[], "subjectMotionRequired":true,
                "priority":"NORMAL", "soundEvents":[],
                "shots":[{
                  "segmentIds":["hook","answer"], "imagePrompt":"A planet from orbit",
                  "videoPrompt":"Clouds race across the surface", "characters":[], "mustNot":[], "transitionFrames":0
                }]
              }]
            }
            """;

    @Test
    void assemblesTheExistingArtifactFromOneSceneList() {
        var result = WorkerScenesAnswer.assemble(INPUT, ANSWER);
        var scene = result.scenes().getFirst();
        assertThat(scene.id()).isEqualTo("s1");
        assertThat(scene.order()).isEqualTo(1);
        assertThat(scene.narration()).isEqualTo("What if Earth stopped? The air would keep moving.");
        assertThat(scene.subtitleText()).isEqualTo(scene.narration());
        assertThat(scene.estimatedDurationMs()).isEqualTo(INPUT.script().estimatedDurationMs());
        assertThat(result.dynamicPlan().scenes().getFirst().id()).isEqualTo(scene.id());
        assertThat(result.spec().scenes().getFirst().segmentIds()).isEqualTo(scene.segmentIds());
        assertThat(result.spec().thumbnail().shotId()).isEqualTo(result.spec().shots().getFirst().id());
        assertThat(result.spec().scriptHash()).isEqualTo(HASH);
        assertThat(result.spec().review(INPUT.script(), HASH, List.of()).decision())
                .isEqualTo(ProductionSpec.Decision.PASS);
        assertThat(WorkerScenesAnswer.schema().get("required").toString()).contains("scenes").doesNotContain("spec");
    }

    @Test
    void rejectsModelSuppliedHashAndUnboundReferences() {
        assertThatThrownBy(() -> WorkerScenesAnswer.assemble(INPUT, ANSWER.replace("\"mood\":null",
                "\"mood\":null,\"scriptHash\":\"forged\""))).isInstanceOf(WorkerOutputContract.Violation.class);
        assertThatThrownBy(() -> WorkerScenesAnswer.assemble(INPUT, ANSWER.replace("\"hook\"", "\"unknown\"")))
                .hasMessageContaining("unknown script segment");
        assertThatThrownBy(() -> WorkerScenesAnswer.assemble(INPUT, ANSWER.replace("\"shotNumber\":1", "\"shotNumber\":2")))
                .hasMessageContaining("unknown shot");
    }
}
