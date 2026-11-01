package com.kiwi.server.service;

import com.kiwi.server.exception.ValidationException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KeyValidatorTest {
    private static final String ENCRYPTION = "encryption-key";
    private static final String SIGNING = "identity-signing-key";

    @Test
    void acceptsValuesAtTheLengthLimits() {
        String maxKey = "k".repeat(KeyValidator.MAX_KEY_CHARS);

        assertDoesNotThrow(
                () -> KeyValidator.requireValid(maxKey, maxKey));
    }

    @Test
    void rejectsMissingAndBlankValues() {
        for (String blank : new String[]{null, "", "   ", "\t\n"}) {
            assertThrows(ValidationException.class,
                    () -> KeyValidator.requireValid(blank, SIGNING));
            assertThrows(ValidationException.class,
                    () -> KeyValidator.requireValid(ENCRYPTION, blank));
        }
    }

    @Test
    void rejectsOversizedValues() {
        String oversizedKey = "k".repeat(KeyValidator.MAX_KEY_CHARS + 1);

        assertThrows(ValidationException.class,
                () -> KeyValidator.requireValid(oversizedKey, SIGNING));
        assertThrows(ValidationException.class,
                () -> KeyValidator.requireValid(ENCRYPTION, oversizedKey));
    }

    @Test
    void doesNotTrimAcceptedValues() {
        assertDoesNotThrow(
                () -> KeyValidator.requireValid("  key  ", "  signing  "));
    }
}
