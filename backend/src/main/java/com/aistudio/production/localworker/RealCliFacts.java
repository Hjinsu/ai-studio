package com.aistudio.production.localworker;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Reads what {@link RealCliGate} judges: database rows, this PC's DPAPI-protected activation secret, the process
 * environment and the installed CLI binaries. Anything that cannot be read counts as missing.
 */
final class RealCliFacts {
    private RealCliFacts() {}

    static RealCliGate.Facts read(JdbcTemplate jdbc, Environment config, boolean startupConfirmed) {
        var installation = jdbc.query("SELECT environment, installation_id FROM app_installation WHERE id = 1",
                (rs, n) -> new RealCliGate.Installation(rs.getString(1), rs.getString(2))).stream().findFirst()
                .orElse(null);
        var registration = jdbc.query("""
                SELECT installation_id, secret_sha256, expires_at, revoked_at FROM operating_pc_registration
                WHERE revoked_at IS NULL ORDER BY id DESC LIMIT 1
                """, (rs, n) -> new RealCliGate.Registration(rs.getString(1), rs.getString(2), instant(rs.getTimestamp(3)),
                instant(rs.getTimestamp(4)))).stream().findFirst().orElse(null);
        List<RealCliGate.SubscriptionCheck> checks = jdbc.query("""
                SELECT provider, auth_method, cli_sha256, usage_credits_off, balance_zero, auto_reload_off, no_api_key,
                       expires_at, invalidated_at
                FROM subscription_check WHERE invalidated_at IS NULL
                """, (rs, n) -> new RealCliGate.SubscriptionCheck(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getBoolean(4), rs.getBoolean(5), rs.getBoolean(6), rs.getBoolean(7), instant(rs.getTimestamp(8)),
                instant(rs.getTimestamp(9))));
        Map<String, String> pinned = new LinkedHashMap<>();
        Map<String, String> actual = new LinkedHashMap<>();
        for (String provider : RealCliGate.REQUIRED_CLI_FILES) {
            String key = "ai-studio.local-worker.cli." + provider.toLowerCase(java.util.Locale.ROOT).replace('_', '-');
            String path = config.getProperty(key + "-path", "");
            String sha = config.getProperty(key + "-sha256", "");
            if (!sha.isBlank()) {
                pinned.put(provider, sha);
            }
            if (!path.isBlank() && !com.aistudio.localworker.CliExecutables.scriptLauncher(path)) {
                String actualSha = configuredFileSha256(path); // a .cmd/.bat/.ps1 pin never matches
                if (actualSha != null) {
                    actual.put(provider, actualSha);
                }
            }
        }
        return new RealCliGate.Facts(config.getProperty("ai-studio.local-worker.real-cli-approved", Boolean.class, false),
                true, config.getProperty("ai-studio.installation-id"), installation, registration,
                activationSecretSha256(config.getProperty("ai-studio.local-worker.activation-file", "")),
                startupConfirmed, checks, System.getenv(), pinned, actual, Instant.now());
    }

    /** SHA-256 of the activation secret after DPAPI unprotection by this Windows account; null when impossible. */
    static String activationSecretSha256(String file) {
        if (file.isBlank() || !System.getProperty("os.name", "").startsWith("Windows")) {
            return null;
        }
        try {
            Path path = Path.of(file);
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 4096) {
                return null;
            }
            byte[] secret = com.sun.jna.platform.win32.Crypt32Util.cryptUnprotectData(Files.readAllBytes(path));
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(secret));
            } finally {
                java.util.Arrays.fill(secret, (byte) 0);
            }
        } catch (Exception | Error e) {
            return null;
        }
    }

    static String configuredFileSha256(String path) {
        try {
            Path file = Path.of(path);
            if (!file.isAbsolute() || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    || !file.normalize().equals(file.toRealPath())) {
                return null;
            }
            var digest = MessageDigest.getInstance("SHA-256");
            try (var in = Files.newInputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                for (int n; (n = in.read(buffer)) != -1;) {
                    digest.update(buffer, 0, n);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            return null;
        }
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}
