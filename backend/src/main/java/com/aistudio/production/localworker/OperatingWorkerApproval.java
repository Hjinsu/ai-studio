package com.aistudio.production.localworker;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

import com.aistudio.production.contract.MediaProcessRunner;

import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.aistudio.audit.AuditService;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.shared.db.BudgetControlLock;
import com.aistudio.shared.db.LockRetryingTransactions;

@Service
public class OperatingWorkerApproval {
    public record Status(String bootId, boolean environmentReady, boolean startConfirmed) {}

    private record Installation(String id, String bootId) {}

    private final JdbcTemplate jdbc;
    private final Environment config;
    private final LockRetryingTransactions transactions;
    private final BudgetControlLock control;
    private final AuditService audit;
    private final Clock clock;
    private final BooleanSupplier mediaReady;
    private final String bootId = UUID.randomUUID().toString();
    private boolean confirmedOnce;

    @Autowired
    OperatingWorkerApproval(JdbcTemplate jdbc, Environment config, LockRetryingTransactions transactions,
            BudgetControlLock control, AuditService audit, Clock clock, ObjectProvider<MediaProcessRunner> media) {
        this(jdbc, config, transactions, control, audit, clock, () -> {
            var runner = media.getIfAvailable();
            return runner != null && runner.ready();
        });
    }

    OperatingWorkerApproval(JdbcTemplate jdbc, Environment config, LockRetryingTransactions transactions,
            BudgetControlLock control, AuditService audit, Clock clock, BooleanSupplier mediaReady) {
        this.jdbc = jdbc;
        this.config = config;
        this.transactions = transactions;
        this.control = control;
        this.audit = audit;
        this.clock = clock;
        this.mediaReady = mediaReady;
    }

    public void register(Actor actor) throws java.io.IOException, java.security.NoSuchAlgorithmException {
        requireAdmin(actor);
        Instant expires = Instant.parse(config.getRequiredProperty("ai-studio.local-worker.registration-expires-at"));
        if (!expires.isAfter(clock.instant()) || !System.getProperty("os.name", "").startsWith("Windows")) {
            throw new IllegalStateException("Windows and a future explicit registration expiry are required");
        }
        String fingerprint = checkEnvironment(true);
        Path file = Path.of(config.getRequiredProperty("ai-studio.local-worker.activation-file"));
        if (!file.isAbsolute() || !file.getParent().normalize().equals(file.getParent().toRealPath())
                || Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("A new absolute activation file is required");
        }
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        try {
            String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(secret));
            byte[] encrypted = com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(secret);
            transactions.run(() -> {
                    control.exclusive();
                    var installation = installation();
                    if (installation == null || jdbc.queryForObject("""
                            SELECT COUNT(*) FROM operating_pc_registration
                             WHERE revoked_at IS NULL AND expires_at > UTC_TIMESTAMP(6)
                            """, Integer.class) != 0) {
                        throw new IllegalStateException("The database must be this PRODUCTION installation without an active registration");
                    }
                    try {
                        Files.write(file, encrypted, StandardOpenOption.CREATE_NEW);
                    } catch (java.io.IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                    jdbc.update("""
                            INSERT INTO operating_pc_registration
                                (installation_id, secret_sha256, registered_by, expires_at, environment_sha256)
                            VALUES (?, ?, ?, ?, ?)
                            """, installation.id(), sha, actor.userId(), java.sql.Timestamp.from(expires), fingerprint);
                    audit.record(actor, "OPERATING_WORKER_REGISTERED", "app_installation", installation.id(),
                            Map.of("expiresAt", expires.toString()));
            });
        } catch (java.io.UncheckedIOException e) {
            throw e.getCause();
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
    }

    public void revoke(Actor actor) {
        requireAdmin(actor);
        transactions.run(() -> {
            control.exclusive();
            var installation = installation();
            if (installation == null) {
                throw new IllegalStateException("The database is not this PRODUCTION installation");
            }
            jdbc.update("""
                    UPDATE operating_pc_registration SET revoked_at = UTC_TIMESTAMP(6)
                     WHERE installation_id = ? AND revoked_at IS NULL
                    """, installation.id());
            jdbc.update("UPDATE app_installation SET boot_id = NULL WHERE id = 1");
            audit.record(actor, "OPERATING_WORKER_REVOKED", "app_installation", installation.id(), Map.of());
        });
    }

    public Status status() {
        String sha = localSecret();
        String fingerprint = fingerprint(false);
        return transactions.execute(() -> {
            control.shared();
            var installation = installation();
            boolean ready = matches(installation, sha, fingerprint);
            return new Status(bootId, ready, ready && bootId.equals(installation.bootId()));
        });
    }

    public synchronized boolean confirm(Actor actor, String expectedBoot) {
        requireAdmin(actor);
        String sha = localSecret();
        String fingerprint = fingerprint(true);
        boolean confirmed = transactions.execute(() -> {
            control.exclusive();
            var installation = installation();
            boolean ready = bootId.equals(expectedBoot) && matches(installation, sha, fingerprint)
                    && (!confirmedOnce || bootId.equals(installation.bootId()));
            if (ready && !bootId.equals(installation.bootId())) {
                jdbc.update("UPDATE app_installation SET boot_id = ? WHERE id = 1", bootId);
                audit.record(actor, "OPERATING_WORKER_START_CONFIRMED", "app_installation", installation.id(),
                        Map.of("bootId", bootId));
            } else if (!ready) {
                audit.record(actor, "OPERATING_WORKER_START_DENIED", AuditService.Outcome.DENIED,
                        "app_installation", installation == null ? null : installation.id(), null, Map.of("bootId", bootId));
            }
            return ready;
        });
        confirmedOnce |= confirmed;
        return confirmed;
    }

    /** Evaluates boot readiness from this process's protected installation evidence. */
    boolean automaticallyVerifiedLocked() {
        return matches(installation(), localSecret(), fingerprint(true));
    }

    boolean confirmedLocked() {
        var installation = installation();
        return installation != null && bootId.equals(installation.bootId())
                && matches(installation, localSecret(), fingerprint(false));
    }

    private Installation installation() {
        String expected = config.getProperty("ai-studio.installation-id");
        return jdbc.query("""
                SELECT installation_id, boot_id FROM app_installation
                 WHERE id = 1 AND environment = 'PRODUCTION' AND installation_id = ?
                """, (rs, n) -> new Installation(rs.getString(1), rs.getString(2)), expected)
                .stream().findFirst().orElse(null);
    }

    private boolean matches(Installation installation, String sha, String fingerprint) {
        return installation != null && sha != null && fingerprint != null && jdbc.queryForObject("""
                SELECT COUNT(*) FROM operating_pc_registration
                 WHERE installation_id = ? AND secret_sha256 = ? AND environment_sha256 = ?
                   AND revoked_at IS NULL AND expires_at > UTC_TIMESTAMP(6)
                """, Integer.class, installation.id(), sha, fingerprint) == 1;
    }

    private String localSecret() {
        return RealCliFacts.activationSecretSha256(config.getProperty("ai-studio.local-worker.activation-file", ""));
    }

    private static void requireAdmin(Actor actor) {
        if (actor == null || actor.type() != AuditService.ActorType.ADMIN || actor.userId() == null) {
            throw new IllegalStateException("Administrator authentication is required");
        }
    }

    private String checkEnvironment(boolean probeWrites) {
        String hash = OperatingWorkerEnvironment.fingerprint(config, probeWrites);
        if (!mediaReady.getAsBoolean()) {
            throw new IllegalStateException("The protected FFmpeg environment is unavailable");
        }
        return hash;
    }

    private String fingerprint(boolean probeWrites) {
        try {
            return checkEnvironment(probeWrites);
        } catch (IllegalStateException unavailable) {
            return null;
        }
    }
}
