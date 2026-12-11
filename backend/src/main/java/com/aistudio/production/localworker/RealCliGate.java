package com.aistudio.production.localworker;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Every precondition of a real subscription CLI run (V2-05C design 2-1, 3-3, 3-5), judged one by one and failing
 * closed. Copying the database, the configuration, or both is not enough: the activation secret is protected by this
 * Windows account (DPAPI) and only its hash is in the database, and each process start needs a person's confirmation.
 * Since V28 the subscription check and pinned CLI are judged per AI: an AI that is ready may run while the other is
 * not, and an AI that is not ready never runs.
 */
public final class RealCliGate {
    /** One judged condition. {@code detail} names what is missing; it never contains a secret. */
    public record Condition(String id, boolean met, String detail) {}

    public record Report(List<Condition> conditions) {
        /** Every common condition holds and at least one AI is ready; each run still needs its own AI ready. */
        public boolean allowed() {
            return engineReady("CLAUDE") || engineReady("CODEX");
        }

        /** The common conditions and this AI's own subscription check and pinned CLI. */
        public boolean engineReady(String engine) {
            return conditions.stream().filter(c -> !ENGINE_CONDITIONS.contains(c.id()) || c.id().endsWith("_" + engine))
                    .allMatch(Condition::met) && conditions.stream().anyMatch(c -> c.id().endsWith("_" + engine));
        }

        public List<String> unmet() {
            return conditions.stream().filter(c -> !c.met()).map(c -> c.id() + ": " + c.detail()).toList();
        }
    }

    public record Installation(String environment, String installationId) {}

    public record Registration(String installationId, String secretSha256, Instant expiresAt, Instant revokedAt) {}

    /** A person's check of one subscription, as stored in {@code subscription_check}. */
    public record SubscriptionCheck(String provider, String authMethod, String cliSha256, boolean usageCreditsOff,
            boolean balanceZero, boolean autoReloadOff, boolean noApiKey, Instant expiresAt, Instant invalidatedAt) {}

    /**
     * What the gate looks at. {@code localSecretSha256} is the hash of the DPAPI-unprotected activation secret of this
     * PC, null when there is none or it cannot be unprotected here.
     */
    public record Facts(boolean approved, boolean realExecutor, String configuredInstallationId, Installation installation,
            Registration registration, String localSecretSha256, boolean startupConfirmed,
            List<SubscriptionCheck> checks, Map<String, String> environment, Map<String, String> pinnedCli,
            Map<String, String> actualCli, Instant now) {}

    /** Variables that would move a CLI off the subscription login or onto paid API access (design 3-2, 4-5). */
    static final List<String> FORBIDDEN_PREFIXES = List.of("ANTHROPIC_", "CLAUDE_CODE_OAUTH", "CLAUDE_CODE_USE_",
            "OPENAI_", "CODEX_API", "AWS_BEARER_TOKEN_BEDROCK", "GOOGLE_APPLICATION_CREDENTIALS");

    static final List<String> REQUIRED_CLI_FILES = List.of("CLAUDE", "CODEX", "CODEX_NODE");

    /** The pinned files each AI's CLI needs (V28: an AI is judged on its own files). */
    static final Map<String, List<String>> ENGINE_CLI_FILES = Map.of("CLAUDE", List.of("CLAUDE"),
            "CODEX", List.of("CODEX", "CODEX_NODE"));

    static final List<String> ENGINE_CONDITIONS = List.of("SUBSCRIPTION_CLAUDE", "SUBSCRIPTION_CODEX",
            "CLI_PINNED_CLAUDE", "CLI_PINNED_CODEX");

    private RealCliGate() {}

    private static boolean validSha(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }

    public static Report evaluate(Facts f) {
        List<Condition> out = new ArrayList<>();
        out.add(new Condition("REAL_EXECUTOR", f.realExecutor(), "this build has no real subscription CLI executor"));
        out.add(new Condition("USER_APPROVAL", f.approved(), "ai-studio.local-worker.real-cli-approved is not true"));
        boolean environment = f.installation() != null && "PRODUCTION".equals(f.installation().environment())
                && f.configuredInstallationId() != null
                && f.configuredInstallationId().equals(f.installation().installationId());
        out.add(new Condition("ENVIRONMENT", environment, "the database is not this PRODUCTION installation"));
        Registration r = f.registration();
        boolean registered = r != null && environment && r.installationId().equals(f.installation().installationId())
                && r.revokedAt() == null && r.expiresAt() != null && r.expiresAt().isAfter(f.now())
                && f.localSecretSha256() != null && f.localSecretSha256().equals(r.secretSha256());
        out.add(new Condition("OPERATING_PC", registered,
                "no valid registration matches this PC's protected activation secret"));
        out.add(new Condition("STARTUP_CONFIRMATION", f.startupConfirmed(),
                "no administrator confirmed this start of the application"));
        for (String provider : List.of("CLAUDE", "CODEX")) {
            boolean valid = f.checks().stream().anyMatch(c -> provider.equals(c.provider()) && c.invalidatedAt() == null
                    && c.expiresAt() != null && c.expiresAt().isAfter(f.now()) && c.usageCreditsOff() && c.autoReloadOff()
                    && c.noApiKey() && "SUBSCRIPTION".equals(c.authMethod())
                    && ("CLAUDE".equals(provider) || c.balanceZero())
                    && validSha(c.cliSha256()) && c.cliSha256().equals(f.actualCli().get(provider)));
            out.add(new Condition("SUBSCRIPTION_" + provider, valid,
                    "no valid person check of the " + provider + " subscription for the installed CLI"));
        }
        List<String> forbidden = f.environment().keySet().stream()
                .filter(name -> FORBIDDEN_PREFIXES.stream().anyMatch(p -> name.toUpperCase(java.util.Locale.ROOT).startsWith(p)))
                .sorted().toList();
        out.add(new Condition("NO_API_KEYS", forbidden.isEmpty(), "forbidden variables are set: " + forbidden));
        for (String engine : List.of("CLAUDE", "CODEX")) {
            boolean pinned = ENGINE_CLI_FILES.get(engine).stream().allMatch(file -> {
                String expected = f.pinnedCli().get(file);
                return validSha(expected) && expected.equals(f.actualCli().get(file));
            });
            out.add(new Condition("CLI_PINNED_" + engine, pinned, "CLAUDE".equals(engine)
                    ? "the Claude executable is not pinned or has changed"
                    : "the Codex entrypoint or Node runtime is not pinned or has changed"));
        }
        return new Report(List.copyOf(out));
    }
}
