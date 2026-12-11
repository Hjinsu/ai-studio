package com.aistudio.production.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import com.aistudio.production.contract.MediaStore.Attempt;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.media.storage.WorkspaceMediaStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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

    @Test
    void scheduledDeliverySavesTheVerifiedMediaOnceToAMockedMybox(@TempDir Path scratch) throws Exception {
        Path storageRoot = scratch.toRealPath();
        var store = new WorkspaceMediaStore(storageRoot);
        var target = new MyboxDelivery.Target(11, 12, 13, 14, 15, "a".repeat(64), "2026-12");
        byte[] bytes = new byte[] {0, 0, 0, 12, 'f', 't', 'y', 'p', 'm', 'p', '4', '2'};
        var video = asset(store, 16, Role.MP4, "video/mp4", bytes);
        var manifest = asset(store, 17, Role.MANIFEST, "application/json", ("""
                {"scriptSha256":"%s","mp4Sha256":"%s","finalVision":{
                  "input":{"mediaSha256":"%s","kind":"FINAL","stage":"QC"},"result":{"verdict":"PASS"}}}
                """.formatted(target.scriptSha(), video.sha256(), video.sha256()))
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var report = asset(store, 18, Role.QC_REPORT, "application/json", "{\"pass\":true}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var jdbc = mock(JdbcTemplate.class);
        var media = mock(MediaReadMapper.class);
        when(media.list(target.request())).thenReturn(List.of(video, manifest, report));
        var delivered = new AtomicBoolean();
        when(jdbc.queryForList(anyString(), eq(Long.class), any())).thenAnswer(call ->
                delivered.get() ? List.of() : List.of(target.request()));
        when(jdbc.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), any(Object[].class))).thenAnswer(call ->
                call.<String>getArgument(0).contains("SELECT p.id,c.current_revision_id")
                        ? List.of(target) : List.of(new MyboxDelivery.Delivery(target.revision(), video.id(),
                                video.sha256(), "root", null)));
        when(jdbc.update(anyString(), any(Object[].class))).thenAnswer(call -> {
            if (call.<String>getArgument(0).contains("status='DELIVERED'")) {
                delivered.set(true);
            }
            return 1;
        });
        var token = Files.writeString(scratch.resolve("fixture-token"), "mbx_pat_" + "fixture");
        var delivery = new MyboxDelivery(jdbc, media, json, storageRoot.toString(), token.toString(), "root",
                "2026-01-01T00:00:00Z");
        var upload = mock(java.net.http.HttpRequest.class);
        var uploaded = new AtomicBoolean();
        try (var construction = mockConstruction(MyboxClient.class, (client, context) -> {
            when(client.rootFolder("AI-Studio")).thenReturn("root");
            when(client.folder(anyString(), anyString())).thenReturn("folder");
            when(client.findVerified(eq("folder"), eq("final-" + video.sha256() + ".mp4"),
                    eq(video.byteLength()), eq(video.sha256()))).thenAnswer(call ->
                            uploaded.get() ? new MyboxClient.Remote("remote-file", bytes.length) : null);
            when(client.prepareUpload(anyString(), anyString(), eq(video.byteLength()), any(FileChannel.class)))
                    .thenAnswer(call -> {
                        var source = call.<FileChannel>getArgument(3);
                        ByteBuffer content = ByteBuffer.allocate(bytes.length);
                        assertThat(source.read(content)).isEqualTo(bytes.length);
                        assertThat(content.array()).isEqualTo(bytes);
                        return upload;
                    });
            doAnswer(call -> {
                assertThat(uploaded.compareAndSet(false, true)).isTrue();
                return null;
            }).when(client).upload(upload);
        })) {
            delivery.process();
            delivery.process();
            assertThat(delivered).isTrue();
            assertThat(construction.constructed()).hasSize(1);
            verify(construction.constructed().getFirst()).upload(upload);
        }
    }

    private static MediaReadMapper.Asset asset(WorkspaceMediaStore store, long id, Role role, String mime, byte[] bytes)
            throws Exception {
        var attempt = new Attempt(13, 14, 15, id, 1);
        var identity = store.stage(attempt, role, new ByteArrayInputStream(bytes), bytes.length);
        store.commit(attempt, role, identity);
        return new MediaReadMapper.Asset(id, id, 1, ProductionStage.QC, role, mime, identity.bytes(),
                identity.sha256(), attempt.relativePath(role), "final", "ADOPTED");
    }
}
