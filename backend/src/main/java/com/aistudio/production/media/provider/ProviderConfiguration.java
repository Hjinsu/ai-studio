package com.aistudio.production.media.provider;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the approved SKUs. Real dispatch additionally needs the shared real-dispatch switch (default off).
 * {@code fake-transport=true} (local end-to-end tests only) replaces the network with {@link FakeProviderHttp}:
 * no socket is opened, results are marked FAKE and placeholder credentials are used instead of any real key.
 * Fake dispatch additionally requires its own switch and a guarded local test database.
 */
@Configuration
@EnableConfigurationProperties(ProviderProperties.class)
class ProviderConfiguration {
    private static final Logger log = LoggerFactory.getLogger(ProviderConfiguration.class);

    @Bean
    MediaSuppliers mediaSuppliers(ProviderProperties properties, JsonMapper json,
            @Value("${ai-studio.production.media.providers.fake-transport:false}") boolean fake,
            @Value("${ai-studio.production.media.providers.fake-video-file:}") String fakeVideo) {
        var approved = properties.skus().stream().map(ProviderProperties.Sku::approved).toList();
        if (!fake) {
            return new MediaSuppliers(approved, new ProviderHttp.Jdk(), () -> System.getenv(properties.geminiKeyEnv()),
                    () -> System.getenv(properties.falKeyEnv()), () -> System.getenv("FAL_BILLING_KEY"), json, Clock.systemUTC());
        }
        Path clip = fakeVideo.isBlank() ? null : Path.of(fakeVideo);
        if (clip == null || !(Files.isRegularFile(clip) || Files.isDirectory(clip))) {
            throw new IllegalStateException("fake-transport requires fake-video-file (a local 720x1280 MP4 or a directory of <seconds>s.mp4)");
        }
        Map<String, String> apps = new LinkedHashMap<>();
        approved.stream().filter(sku -> sku.queueAppPath() != null).forEach(sku -> apps.put(sku.endpoint(), sku.queueAppPath()));
        log.warn("Media suppliers use the OFFLINE FAKE transport; results are synthetic and marked FAKE");
        return new MediaSuppliers(approved, new FakeProviderHttp(apps, clip, json), () -> "fake-gemini-key-000000000000",
                () -> "fake:fake-secret", json, Clock.systemUTC());
    }
}
