package com.kiwi.server.service;

import com.kiwi.server.exception.ValidationException;

public final class KeyValidator {
    public static final int MAX_KEY_CHARS = 16_384;

    private KeyValidator() {
    }

    public static void requireValid(String encryptionPublicKey,
                                    String identitySigningPublicKey) {
        requireText(encryptionPublicKey, "encryptionPublicKey");
        requireText(identitySigningPublicKey, "identitySigningPublicKey");
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new ValidationException(field + " is required");
        }
        if (value.length() > MAX_KEY_CHARS) {
            throw new ValidationException(field + " is too long");
        }
    }
}
