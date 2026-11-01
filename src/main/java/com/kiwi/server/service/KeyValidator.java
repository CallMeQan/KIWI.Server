package com.kiwi.server.service;

import com.kiwi.server.exception.ValidationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Presence and length checks only. Key values are opaque: they are never
 * trimmed, decoded, parsed, or verified here.
 */
public final class KeyValidator {
    private static final Logger logger = LoggerFactory.getLogger(KeyValidator.class);

    public static final int MAX_KEY_CHARS = 16_384;

    private KeyValidator() {
    }

    public static void requireValid(String encryptionPublicKey,
                                    String identitySigningPublicKey) {
        logger.debug("Validating key bundle fields");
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
