package com.kiwi.server.service;

import com.kiwi.server.exception.ValidationException;

/**
 * Presence and length checks only. Key values are opaque: they are never
 * trimmed, decoded, parsed, or verified here.
 */
public final class KeyValidator {
    public static final int MAX_KEY_CHARS = 16_384;
    public static final int MAX_SIGNATURE_CHARS = 32_768;

    private KeyValidator() {
    }

    public static void requireValid(String identityKey, String signedPreKey,
                                    String preKeySignature) {
        requireText(identityKey, "identityKey", MAX_KEY_CHARS);
        requireText(signedPreKey, "signedPreKey", MAX_KEY_CHARS);
        requireText(preKeySignature, "preKeySignature", MAX_SIGNATURE_CHARS);
    }

    private static void requireText(String value, String field, int maxChars) {
        if (value == null || value.isBlank()) {
            throw new ValidationException(field + " is required");
        }
        if (value.length() > maxChars) {
            throw new ValidationException(field + " is too long");
        }
    }
}
