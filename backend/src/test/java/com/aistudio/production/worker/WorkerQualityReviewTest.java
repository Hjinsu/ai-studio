package com.aistudio.production.worker;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkerQualityReviewTest {
    private static final String RESPONSE = """
            {"result":{"verdict":"PASS"},"quality":{
              "science":{"points":20,"reason":"Action follows the plan"},
              "visual":{"points":20,"reason":"Clear image"},
              "consistency":{"points":30,"reason":"Matches supplied reference"},
              "motion":{"points":null,"reason":"Motion is not visible in the still"},
              "direction":{"points":10,"reason":"Subject framed clearly"},
              "sound":{"points":null,"reason":"No audio in the image"}
            }}
            """;

    @Test
    void normalizesOnlyObservedCriteriaAndKeepsTheRequiredVerdict() {
        var review = WorkerQualityReview.read(WorkerQualityReview.Kind.IMAGE, RESPONSE);
        assertThat(review.score()).isEqualTo(89);
        assertThat(review.result()).isEqualTo("{\"verdict\":\"PASS\"}");
        assertThat(review.assessment()).contains("Motion is not visible");
    }

    @Test
    void rejectsPointsOutsideTheBandOrForAnExcludedCriterion() {
        assertThatThrownBy(() -> WorkerQualityReview.read(WorkerQualityReview.Kind.IMAGE,
                RESPONSE.replace("\"points\":30", "\"points\":31"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WorkerQualityReview.read(WorkerQualityReview.Kind.IMAGE,
                RESPONSE.replace("null,\"reason\":\"No audio", "0,\"reason\":\"No audio")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
