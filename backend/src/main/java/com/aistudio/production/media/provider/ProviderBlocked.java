package com.aistudio.production.media.provider;

/** A supplier refused to quote or send before any network call. Nothing was dispatched. */
public final class ProviderBlocked extends RuntimeException {
    private final String code;

    public ProviderBlocked(String code, String message) {
        super(message);
        if (code == null || !code.matches("[A-Z0-9_]{1,64}")) {
            throw new IllegalArgumentException("Invalid provider code");
        }
        this.code = code;
    }

    public String code() {
        return code;
    }
}
