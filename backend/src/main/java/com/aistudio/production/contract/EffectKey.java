package com.aistudio.production.contract;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class EffectKey {
    private EffectKey() {}

    public static String forInput(long requestId, ProductionStage stage, String targetKey, int generation) {
        if (requestId < 1 || stage == null || targetKey == null || targetKey.isBlank() || generation < 1) {
            throw new IllegalArgumentException("Invalid logical effect identity");
        }
        return sha256(requestId + ":" + stage.name() + ":" + targetKey.length() + ":" + targetKey + ":" + generation);
    }

    /** Attempt 1 keeps the {@link #forInput} identity; later attempts use a prefixed one that cannot collide with it. */
    public static String forAttempt(long requestId, ProductionStage stage, String targetKey, int generation, int retry) {
        if (retry < 1) {
            throw new IllegalArgumentException("Invalid effect attempt");
        }
        String first = forInput(requestId, stage, targetKey, generation);
        return retry == 1 ? first : sha256("retry-1:" + requestId + ":" + stage.name() + ":" + targetKey.length() + ":"
                + targetKey + ":" + generation + ":" + retry);
    }

    private static String sha256(String identity) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
