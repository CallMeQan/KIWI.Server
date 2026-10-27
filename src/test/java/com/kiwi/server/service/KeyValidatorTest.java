package com.kiwi.server.service;

import com.kiwi.server.exception.ValidationException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KeyValidatorTest {
    private static final String KEY = "identity-key";
    private static final String SIGNED = "signed-pre-key";
    private static final String SIGNATURE = "signature";

    @Test
    void acceptsValuesAtTheLengthLimits() {
        String maxKey = "k".repeat(KeyValidator.MAX_KEY_CHARS);
        String maxSignature = "s".repeat(KeyValidator.MAX_SIGNATURE_CHARS);

        assertDoesNotThrow(
                () -> KeyValidator.requireValid(maxKey, maxKey, maxSignature));
    }

    @Test
    void rejectsMissingAndBlankValues() {
        for (String blank : new String[]{null, "", "   ", "\t\n"}) {
            assertThrows(ValidationException.class,
                    () -> KeyValidator.requireValid(blank, SIGNED, SIGNATURE));
            assertThrows(ValidationException.class,
                    () -> KeyValidator.requireValid(KEY, blank, SIGNATURE));
            assertThrows(ValidationException.class,
                    () -> KeyValidator.requireValid(KEY, SIGNED, blank));
        }
    }

    @Test
    void rejectsOversizedValues() {
        String oversizedKey = "k".repeat(KeyValidator.MAX_KEY_CHARS + 1);
        String oversizedSignature = "s".repeat(KeyValidator.MAX_SIGNATURE_CHARS + 1);

        assertThrows(ValidationException.class,
                () -> KeyValidator.requireValid(oversizedKey, SIGNED, SIGNATURE));
        assertThrows(ValidationException.class,
                () -> KeyValidator.requireValid(KEY, oversizedKey, SIGNATURE));
        assertThrows(ValidationException.class,
                () -> KeyValidator.requireValid(KEY, SIGNED, oversizedSignature));
    }

    @Test
    void doesNotTrimAcceptedValues() {
        assertDoesNotThrow(
                () -> KeyValidator.requireValid("  key  ", "  signed  ", "  sig  "));
    }
}
