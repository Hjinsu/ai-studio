package com.aistudio.production.localworker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** V2-05C design 2-1, 3-5: a real subscription CLI run needs every condition; copies and partial setups fail closed. */
class RealCliGateTest {
    private static final Instant NOW = Instant.parse("2026-12-03T00:00:00Z");
    private static final String ID = "11111111-2222-3333-4444-555555555555";
    private static final String SECRET = "a".repeat(64);
    private static final Map<String, String> CLI = Map.of("CLAUDE", "c".repeat(64), "CODEX", "d".repeat(64), "CODEX_NODE", "e".repeat(64));

    /** Everything a real run would need, except the executor this build does not have. */
    private static RealCliGate.Facts complete(boolean executor) {
        return new RealCliGate.Facts(true, executor, ID, new RealCliGate.Installation("PRODUCTION", ID),
                new RealCliGate.Registration(ID, SECRET, NOW.plusSeconds(3600), null), SECRET, true,
                List.of(check("CLAUDE", NOW.plusSeconds(3600)), check("CODEX", NOW.plusSeconds(3600))),
                Map.of("TEMP", "C:\\t"), CLI, CLI, NOW);
    }

    private static RealCliGate.SubscriptionCheck check(String provider, Instant expires) {
        return new RealCliGate.SubscriptionCheck(provider, "SUBSCRIPTION", CLI.get(provider), true, true, true, true,
                expires, null);
    }

    @Test
    void thisBuildNeverAllowsARealRunEvenWithEveryOtherCondition() {
        var report = RealCliGate.evaluate(complete(false));
        assertThat(report.allowed()).isFalse();
        assertThat(report.unmet()).singleElement().asString().startsWith("REAL_EXECUTOR");
        assertThat(RealCliGate.evaluate(complete(true)).allowed()).isTrue(); // the judgement itself is complete
    }

    @Test
    void aCopiedDatabaseOrConfigurationOrBothIsNotTheOperatingPc() {
        var full = complete(true);
        // the configuration of another installation
        assertThat(unmet(with(full, "config", "99999999-2222-3333-4444-555555555555"))).contains("ENVIRONMENT", "OPERATING_PC");
        // DB and configuration copied together, but the protected secret does not unprotect on this PC
        assertThat(unmet(with(full, "secret", null))).containsExactly("OPERATING_PC");
        // a development database
        assertThat(unmet(new RealCliGate.Facts(true, true, ID, new RealCliGate.Installation("DEVELOPMENT", ID),
                full.registration(), SECRET, true, full.checks(), full.environment(), CLI, CLI, NOW)))
                .contains("ENVIRONMENT");
    }

    @Test
    void expiredRevokedOrMissingChecksAndKeysFailClosed() {
        var full = complete(true);
        var expired = new RealCliGate.Facts(true, true, ID, full.installation(), new RealCliGate.Registration(ID, SECRET,
                NOW.minusSeconds(1), null), SECRET, true, full.checks(), full.environment(), CLI, CLI, NOW);
        assertThat(unmet(expired)).containsExactly("OPERATING_PC");
        var oldCheck = new RealCliGate.Facts(true, true, ID, full.installation(), full.registration(), SECRET, true,
                List.of(check("CLAUDE", NOW.minusSeconds(1)), check("CODEX", NOW.plusSeconds(60))), full.environment(),
                CLI, CLI, NOW);
        assertThat(unmet(oldCheck)).containsExactly("SUBSCRIPTION_CLAUDE");
        var key = new RealCliGate.Facts(true, true, ID, full.installation(), full.registration(), SECRET, true,
                full.checks(), Map.of("ANTHROPIC_API_KEY", "x", "OpenAI_Api_Key", "y"), CLI, CLI, NOW);
        assertThat(RealCliGate.evaluate(key).unmet()).singleElement().asString().contains("ANTHROPIC_API_KEY")
                .contains("OpenAI_Api_Key");
        var updatedCli = new RealCliGate.Facts(true, true, ID, full.installation(), full.registration(), SECRET, true,
                full.checks(), full.environment(), CLI, Map.of("CLAUDE", "e".repeat(64), "CODEX", "d".repeat(64)), NOW);
        assertThat(unmet(updatedCli)).containsExactly("SUBSCRIPTION_CLAUDE", "CLI_PINNED_CLAUDE", "CLI_PINNED_CODEX");
        var noConfirmation = new RealCliGate.Facts(false, true, ID, full.installation(), full.registration(), SECRET,
                false, full.checks(), full.environment(), CLI, CLI, NOW);
        assertThat(unmet(noConfirmation)).containsExactly("USER_APPROVAL", "STARTUP_CONFIRMATION");
        var noRuntime = new RealCliGate.Facts(true, true, ID, full.installation(), full.registration(), SECRET,
                true, full.checks(), full.environment(), CLI, Map.of("CLAUDE", CLI.get("CLAUDE"),
                        "CODEX", CLI.get("CODEX")), NOW);
        assertThat(unmet(noRuntime)).containsExactly("CLI_PINNED_CODEX");
        // V28: Claude stays ready when only the Codex runtime is missing; Codex does not.
        assertThat(RealCliGate.evaluate(noRuntime).engineReady("CLAUDE")).isTrue();
        assertThat(RealCliGate.evaluate(noRuntime).engineReady("CODEX")).isFalse();
        assertThat(RealCliGate.evaluate(noRuntime).allowed()).isTrue();
        assertThat(RealCliGate.evaluate(oldCheck).engineReady("CLAUDE")).isFalse();
        assertThat(RealCliGate.evaluate(oldCheck).engineReady("CODEX")).isTrue();
        // a common condition stops both AIs
        assertThat(RealCliGate.evaluate(noConfirmation).engineReady("CLAUDE")).isFalse();
        assertThat(RealCliGate.evaluate(noConfirmation).engineReady("CODEX")).isFalse();
        assertThat(RealCliGate.evaluate(noConfirmation).allowed()).isFalse();
        assertThat(RealCliGate.evaluate(key).allowed()).isFalse();
    }

    @Test
    void missingOrMalformedBinaryHashesCannotSatisfyAccountEvidence() {
        var full = complete(true);
        var checks = List.of(new RealCliGate.SubscriptionCheck("CLAUDE", "SUBSCRIPTION", null,
                true, true, true, true, NOW.plusSeconds(60), null), check("CODEX", NOW.plusSeconds(60)));
        var missing = new RealCliGate.Facts(true, true, ID, full.installation(), full.registration(), SECRET,
                true, checks, full.environment(), CLI, Map.of("CODEX", CLI.get("CODEX")), NOW);
        assertThat(unmet(missing)).containsExactly("SUBSCRIPTION_CLAUDE", "CLI_PINNED_CLAUDE", "CLI_PINNED_CODEX");
        assertThat(RealCliGate.evaluate(missing).allowed()).isFalse();
        assertThat(RealCliFacts.configuredFileSha256("relative.exe")).isNull();
        assertThat(RealCliFacts.configuredFileSha256("bad\0path")).isNull();
    }

    @Test
    void theActivationSecretIsReadOnlyThroughDpapiOfThisAccount(@TempDir Path dir) throws Exception {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"), "DPAPI is Windows only");
        byte[] secret = "activation-secret-for-test".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Path protectedFile = dir.resolve("activation.bin");
        Files.write(protectedFile, com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(secret));
        String expected = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(secret));
        assertThat(RealCliFacts.activationSecretSha256(protectedFile.toString())).isEqualTo(expected);
        Path plain = dir.resolve("plain.bin");
        Files.write(plain, secret); // a copied plain value is not a protected secret
        assertThat(RealCliFacts.activationSecretSha256(plain.toString())).isNull();
        assertThat(RealCliFacts.activationSecretSha256(dir.resolve("missing.bin").toString())).isNull();
    }

    private static RealCliGate.Facts with(RealCliGate.Facts f, String what, String value) {
        return new RealCliGate.Facts(f.approved(), f.realExecutor(), "config".equals(what) ? value
                : f.configuredInstallationId(), f.installation(), f.registration(), "secret".equals(what) ? value
                : f.localSecretSha256(), f.startupConfirmed(), f.checks(), f.environment(), f.pinnedCli(), f.actualCli(),
                f.now());
    }

    private static List<String> unmet(RealCliGate.Facts facts) {
        return RealCliGate.evaluate(facts).conditions().stream().filter(c -> !c.met()).map(RealCliGate.Condition::id)
                .toList();
    }
}
