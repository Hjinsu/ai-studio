package com.aistudio.production.localworker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.ConfigurableEnvironment;
import com.aistudio.production.contract.MediaProcessRunner;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.aistudio.ApiTestSupport;
import com.aistudio.TestDatabases;
import com.aistudio.audit.AuditService;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.security.AdminAccountService;
import com.aistudio.shared.db.BudgetControlLock;
import com.aistudio.shared.db.LockRetryingTransactions;

@Tag("integration")
@EnabledOnOs(OS.WINDOWS)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(OperatingWorkerApprovalIT.Fixtures.class)
class OperatingWorkerApprovalIT {
    static final TestDatabases.TestDatabase DB = TestDatabases.create();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        DB.register(registry);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean
        MediaProcessRunner readyFixture() {
            var fake = org.mockito.Mockito.mock(MediaProcessRunner.class);
            org.mockito.Mockito.when(fake.ready()).thenReturn(true);
            return fake;
        }
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired ConfigurableEnvironment applicationEnvironment;
    @Autowired OperatingWorkerApproval operatingWorker;
    @Autowired AuditService audit;
    @Autowired LockRetryingTransactions transactions;
    @Autowired BudgetControlLock control;
    @Autowired AdminAccountService accounts;
    @Autowired MockMvc mvc;
    @TempDir Path root;

    @Test
    void enrollmentConfirmationRestartAndRevocationAreSeparate() throws Exception {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO app_installation (id, environment, installation_id) VALUES (1, 'PRODUCTION', ?)", id);
        var admin = ApiTestSupport.admin(accounts, jdbc);
        Actor actor = Actor.admin(admin.id());
        var config = new MockEnvironment()
                .withProperty("ai-studio.installation-id", id)
                .withProperty("ai-studio.local-worker.activation-file", root.resolve("activation.bin").toString())
                .withProperty("ai-studio.local-worker.registration-expires-at", Instant.now().plusSeconds(3600).toString());
        var binaries = List.of("ai-studio.local-worker.cli.claude", "ai-studio.local-worker.cli.codex",
                "ai-studio.local-worker.cli.codex-node", "ai-studio.production.media.ffmpeg",
                "ai-studio.production.media.ffprobe");
        for (String key : binaries) {
            Path file = Files.writeString(root.resolve(key), "fixture");
            config.setProperty(key + "-path", file.toString());
            config.setProperty(key + "-sha256", RealCliFacts.configuredFileSha256(file.toString()));
        }
        for (String key : List.of("ai-studio.production.worker.exchange-root", "ai-studio.production.media.scratch-root",
                "ai-studio.production.media.character-reference-root", "ai-studio.production.media.audio-library-root")) {
            config.setProperty(key, Files.createDirectory(root.resolve(key)).toString());
        }
        Files.writeString(Path.of(config.getRequiredProperty("ai-studio.production.media.audio-library-root"))
                .resolve("library.json"), "{}");
        Files.writeString(Path.of(config.getRequiredProperty("ai-studio.production.media.character-reference-root"))
                .resolve("references.json"), "{}");
        var fixtureProperties = config.getPropertySources().iterator().next();
        applicationEnvironment.getPropertySources().addFirst(fixtureProperties);
        var first = operatingWorker;
        assertThat(first.confirm(actor, first.status().bootId())).isFalse();
        first.register(actor);
        assertThat(first.status().environmentReady()).isTrue();
        assertThat(first.status().startConfirmed()).isFalse();
        String boot = first.status().bootId();
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/v1/operating-worker/start-confirmation").with(ApiTestSupport.as(admin))
                    .contentType("application/json").content("{\"bootId\":\"" + boot + "\"}"))
                    .andExpect(status().isOk()).andExpect(ApiTestSupport.matchesContract());
        }

        var restarted = service(config);
        assertThat(restarted.status().startConfirmed()).isFalse();
        assertThat(restarted.confirm(actor, boot)).isFalse();
        assertThat(restarted.confirm(actor, restarted.status().bootId())).isTrue();
        assertThat(first.status().startConfirmed()).isFalse();
        assertThat(first.confirm(actor, boot)).isFalse();

        Path claude = Path.of(config.getRequiredProperty(binaries.getFirst() + "-path"));
        Files.writeString(claude, "modified");
        assertThat(restarted.status().environmentReady()).isFalse();
        Files.writeString(claude, "fixture");
        jdbc.update("""
                UPDATE operating_pc_registration
                   SET registered_at = UTC_TIMESTAMP(6) - INTERVAL 2 HOUR,
                       expires_at = UTC_TIMESTAMP(6) - INTERVAL 1 HOUR
                """);
        assertThat(restarted.status().startConfirmed()).isFalse();
        restarted.revoke(actor);
        assertThat(restarted.confirm(actor, restarted.status().bootId())).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE action = 'OPERATING_WORKER_START_CONFIRMED'",
                Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE action = 'OPERATING_WORKER_START_DENIED'",
                Integer.class)).isEqualTo(4);
        applicationEnvironment.getPropertySources().remove(fixtureProperties.getName());
    }

    @Test
    void startConfirmationRequiresAnAdministratorAndCsrf() throws Exception {
        var request = post("/api/v1/operating-worker/start-confirmation")
                .contentType("application/json").content("{\"bootId\":\"" + UUID.randomUUID() + "\"}");
        mvc.perform(request.with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(request.with(user("viewer")).with(csrf())).andExpect(status().isForbidden());
    }

    private OperatingWorkerApproval service(MockEnvironment config) {
        return new OperatingWorkerApproval(jdbc, config, transactions, control, audit, Clock.systemUTC(), () -> true);
    }
}
