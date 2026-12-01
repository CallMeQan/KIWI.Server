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
    void enforcesPasswordLengthInCharacters() {
        assertDoesNotThrow(() -> AuthValidator.requireValidPassword("12345678"));
        assertDoesNotThrow(() -> AuthValidator.requireValidPassword("a".repeat(72)));
        // 72 characters are fine even though they take 144 bytes
        assertDoesNotThrow(() -> AuthValidator.requireValidPassword("é".repeat(72)));
        assertDoesNotThrow(() -> AuthValidator.requireValidPassword("\uD83D\uDE00".repeat(8)));
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidPassword(null));
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidPassword("1234567"));
        // 4 emoji are 8 Java chars and 16 bytes, but only 4 characters
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidPassword("\uD83D\uDE00".repeat(4)));
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidPassword("a".repeat(73)));
        assertThrows(ValidationException.class,
                () -> AuthValidator.requireValidPassword("é".repeat(73)));
    }

    @Test
    void normalizesLoginUsernameWithoutValidatingFormat() {
        assertEquals("alice", AuthValidator.normalizeLoginUsername("  alice  "));
        assertEquals("", AuthValidator.normalizeLoginUsername(null));
    }

    @Test
    void detectsPasswordsOverTheLimit() {
        assertFalse(AuthValidator.exceedsPasswordLimit(null));
        assertFalse(AuthValidator.exceedsPasswordLimit("é".repeat(72)));
        assertTrue(AuthValidator.exceedsPasswordLimit("a".repeat(73)));
    }
}
