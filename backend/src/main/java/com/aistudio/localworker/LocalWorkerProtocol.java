package com.aistudio.localworker;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The authenticated loopback contract between the backend and its local Worker (V2-05C design 4-2). The one-time start
 * secret reaches the Worker only through its inherited standard input; neither side sends it or the session key over
 * the wire. Each call is signed over method, path, sequence, time and body hash with a key derived from the secret and
 * the Worker instance, so a replayed, reordered, stale or altered call is refused.
 */
public final class LocalWorkerProtocol {
    public static final String PREFIX = "/local-worker/v1/";
    public static final String INSTANCE = "X-Worker-Instance";
    public static final String SEQUENCE = "X-Worker-Seq";
    public static final String TIME = "X-Worker-Time";
    public static final String SIGNATURE = "X-Worker-Signature";
    /** Calls older or newer than this, on the caller's clock against the server's, are refused. */
    public static final long WINDOW_MILLIS = 60_000;
    public static final int MAX_BODY = 64 * 1024;

    private LocalWorkerProtocol() {}

    /** The session key of one Worker instance: HMAC-SHA256(secret, "session:" + instance). */
    public static byte[] sessionKey(byte[] secret, String instance) {
        return hmac(secret, ("session:" + instance).getBytes(StandardCharsets.UTF_8));
    }

    public static String sign(byte[] key, String method, String path, long sequence, long time, byte[] body) {
        String canonical = method + "\n" + path + "\n" + sequence + "\n" + time + "\n" + sha256(body);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(key, canonical.getBytes(StandardCharsets.UTF_8)));
    }

    /** Constant-time comparison of a received signature with the expected one. */
    public static boolean verify(byte[] key, String method, String path, long sequence, long time, byte[] body,
            String signature) {
        if (signature == null) {
            return false;
        }
        return MessageDigest.isEqual(sign(key, method, path, sequence, time, body).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII));
    }

    public static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
