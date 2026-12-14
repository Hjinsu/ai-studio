package com.aistudio.production.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.context.ApplicationContext;

import tools.jackson.databind.json.JsonMapper;

/** Runs the real scheduled delivery against the same isolated request and verified asset bytes. */
public final class MockMyboxDelivery {
    private MockMyboxDelivery() {}

    public static void verify(JdbcTemplate jdbc, ApplicationContext context, JsonMapper json, Path storage,
            long request, byte[] expected) throws Exception {
        Path token = Files.createTempFile("mybox-e2e-", ".txt");
        try {
            Files.writeString(token, "mbx_pat_" + "fixture");
            var delivery = new MyboxDelivery(jdbc, context.getBean(MediaReadMapper.class), json, storage.toString(), token.toString(),
                    "fixture-root", "2020-01-01T00:00:00Z");
            var uploaded = new AtomicBoolean();
            String sha = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(expected));
            String filename = "final-" + sha + ".mp4";
            var upload = mock(HttpRequest.class);
            try (var mocks = mockConstruction(MyboxClient.class, (client, construction) -> {
                when(client.rootFolder("AI-Studio")).thenReturn("fixture-root");
                when(client.folder(anyString(), anyString())).thenReturn("fixture-folder");
                when(client.findVerified(eq("fixture-folder"), eq(filename), eq((long) expected.length), eq(sha)))
                        .thenAnswer(call -> uploaded.get() ? new MyboxClient.Remote("fixture-mp4", expected.length) : null);
                when(client.prepareUpload(eq("fixture-folder"), eq(filename), eq((long) expected.length), any(FileChannel.class)))
                        .thenAnswer(call -> {
                            FileChannel channel = call.getArgument(3);
                            var buffer = ByteBuffer.allocate(8192);
                            var digest = java.security.MessageDigest.getInstance("SHA-256");
                            long size = 0;
                            while (channel.read(buffer) > 0) {
                                size += buffer.position();
                                digest.update(buffer.flip());
                                buffer.clear();
                            }
                            assertThat(size).isEqualTo(expected.length);
                            assertThat(java.util.HexFormat.of().formatHex(digest.digest())).isEqualTo(sha);
                            return upload;
                        });
                doAnswer(call -> {
                    assertThat(uploaded.compareAndSet(false, true)).isTrue();
                    return null;
                }).when(client).upload(upload);
            })) {
                delivery.process();
                delivery.process();
                assertThat(uploaded).isTrue();
                assertThat(mocks.constructed()).hasSize(1);
                assertThat(delivery.status(request)).isEqualTo(
                        new MyboxDelivery.View("DELIVERED", "fixture-mp4", Integer.toString(expected.length)));
            }
        } finally {
            Files.deleteIfExists(token);
        }
    }
}
