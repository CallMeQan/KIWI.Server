package com.kiwi.server.service.auth;

import com.kiwi.server.exception.ValidationException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthValidatorTest {
    @Test
    void trimsUsernameAndPreservesCase() {
        assertEquals("Alice", AuthValidator.requireValidUsername("  Alice  "));
    }

    @Test
    void rejectsInvalidUsernames() {
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidUsername(null));
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidUsername("   "));
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidUsername("ab"));
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidUsername("a".repeat(101)));
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidUsername("ali\nce"));
    }

    @Test
    void enforcesPasswordByteBounds() {
        assertDoesNotThrow(() -> AuthValidator.requireValidPassword("12345678"));
        assertDoesNotThrow(() -> AuthValidator.requireValidPassword("é".repeat(36)));
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidPassword(null));
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidPassword("1234567"));
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidPassword("a".repeat(73)));
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidPassword("é".repeat(37)));
    }

    @Test
    void normalizesLoginUsernameWithoutValidatingFormat() {
        assertEquals("alice", AuthValidator.normalizeLoginUsername("  alice  "));
        assertEquals("", AuthValidator.normalizeLoginUsername(null));
    }

    @Test
    void detectsBcryptLimit() {
        assertFalse(AuthValidator.exceedsBcryptLimit(null));
        assertFalse(AuthValidator.exceedsBcryptLimit("a".repeat(72)));
        assertTrue(AuthValidator.exceedsBcryptLimit("a".repeat(73)));
        assertTrue(AuthValidator.exceedsBcryptLimit("é".repeat(37)));
    }
}
