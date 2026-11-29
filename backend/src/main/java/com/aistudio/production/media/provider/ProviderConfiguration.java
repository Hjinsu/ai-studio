package com.aistudio.production.media.provider;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import tools.jackson.databind.json.JsonMapper;

/** Wires the approved SKUs. Real dispatch additionally needs the shared real-dispatch switch (default off). */
@Configuration
@EnableConfigurationProperties(ProviderProperties.class)
class ProviderConfiguration {
    @Bean
    MediaSuppliers mediaSuppliers(ProviderProperties properties, JsonMapper json) {
        return new MediaSuppliers(properties.skus().stream().map(ProviderProperties.Sku::approved).toList(),
                new ProviderHttp.Jdk(), () -> System.getenv(properties.geminiKeyEnv()),
                () -> System.getenv(properties.falKeyEnv()), json, Clock.systemUTC());
    }
}
