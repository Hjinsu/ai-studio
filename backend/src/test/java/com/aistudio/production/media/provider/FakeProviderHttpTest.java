package com.aistudio.production.media.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.ProductionMediaSupplier.Accepted;
import com.aistudio.production.contract.ProductionMediaSupplier.RecoveryCharge;
import com.aistudio.production.contract.ProductionMediaSupplier.Completed;
import com.aistudio.production.contract.ProductionMediaSupplier.JobState;
import com.aistudio.production.media.storage.MediaMetadata;

/** The offline transport answers the real adapters end to end and every result is marked FAKE. */
class FakeProviderHttpTest {
    static final tools.jackson.databind.json.JsonMapper JSON = SupplierContractTest.JSON;

    @TempDir
    Path temp;

    @Test
    void adaptersRoundTripOfflineAndMarkResultsFake() throws Exception {
        Path clip = Files.write(temp.resolve("clip.mp4"), "mp4".getBytes());
        var http = new FakeProviderHttp(Map.of("fal-ai/flux/schnell", "fal-ai/flux",
                "wan/v2.6/image-to-video/flash", "wan/v2.6"), clip, JSON);

        var tts = new GeminiTtsSupplier(SupplierContractTest.tts(true, true), SupplierContractTest.narration(), http,
                () -> "fake-gemini-key-000000000000", JSON, SupplierContractTest.CLOCK);
        var narration = ((Completed) tts.submit(SupplierContractTest.permit(tts.quote(), SupplierContractTest.narration()),
                SupplierContractTest.narration())).result();
        assertThat(narration.payloads()).singleElement().satisfies(p -> {
            assertThat(p.role()).isEqualTo(Role.SOURCE_AUDIO);
            assertThat(JSON.readTree(p.lineageJson()).path("mode").asString()).isEqualTo("FAKE");
            MediaMetadata.require(p, JSON);
        });
        assertThat(narration.proof().evidenceReference()).startsWith("FAKE transport");

        String image = SupplierContractTest.image(720, 1280);
        var flux = new FalQueueSupplier(SupplierContractTest.flux(), image, http, () -> "fake:fake-secret", JSON,
                SupplierContractTest.CLOCK, null);
        var job = ((Accepted) flux.submit(SupplierContractTest.permit(flux.quote(), image), image)).jobId();
        assertThat(flux.poll(job).state()).isEqualTo(JobState.SUCCEEDED);
        var still = flux.retrieve(job, RecoveryCharge.fromQuote(flux.quote()), false);
        assertThat(still.payloads()).singleElement().satisfies(p -> assertThat(p.role()).isEqualTo(Role.SOURCE_IMAGE));
        assertThat(still.proof().evidenceReference()).startsWith("FAKE transport");

        String video = SupplierContractTest.video();
        var wan = new FalQueueSupplier(SupplierContractTest.wan(), video, http, () -> "fake:fake-secret", JSON,
                SupplierContractTest.CLOCK, sha -> SupplierContractTest.FRAME);
        var clipJob = ((Accepted) wan.submit(SupplierContractTest.permit(wan.quote(), video), video)).jobId();
        var moving = wan.retrieve(clipJob, RecoveryCharge.fromQuote(wan.quote()), false);
        assertThat(moving.payloads()).singleElement().satisfies(p -> assertThat(p.role()).isEqualTo(Role.SOURCE_VIDEO));

        assertThat(http.requests()).allSatisfy(r -> assertThat(r).matches(
                "(POST|GET) (generativelanguage\\.googleapis\\.com|queue\\.fal\\.run|fake\\.fal\\.media)/.*"));
        assertThat(http.requests()).contains("POST generativelanguage.googleapis.com/v1beta/interactions",
                "POST queue.fal.run/fal-ai/flux/schnell", "POST queue.fal.run/wan/v2.6/image-to-video/flash");
        assertThat(List.of(narration, still, moving)).hasSize(3);
    }
}
