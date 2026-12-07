package com.aistudio.production.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class MyboxDeliveryTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void requiresTechnicalPassAndFinalVisionForTheApprovedScriptAndExactVideo() {
        String manifest = """
                {"scriptSha256":"script","mp4Sha256":"video","finalVision":{
                  "input":{"mediaSha256":"video","kind":"FINAL","stage":"QC"},
                  "result":{"verdict":"PASS"}}}
                """;
        var pass = json.readTree("{\"pass\":true}");
        assertThat(MyboxDelivery.passesReview("script", "video", json.readTree(manifest), pass)).isTrue();
        assertThat(MyboxDelivery.passesReview("different", "video", json.readTree(manifest), pass)).isFalse();
        assertThat(MyboxDelivery.passesReview("script", "different", json.readTree(manifest), pass)).isFalse();
        assertThat(MyboxDelivery.passesReview("script", "video", json.readTree(manifest.replace("PASS", "UNCERTAIN")),
                pass)).isFalse();
        assertThat(MyboxDelivery.passesReview("script", "video", json.readTree(manifest),
                json.readTree("{\"pass\":false}"))).isFalse();
    }
}
