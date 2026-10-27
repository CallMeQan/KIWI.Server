package com.kiwi.server.auth;

import com.kiwi.server.auth.services.BCryptPasswordHasher;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BCryptPasswordHasherTest {
    private final BCryptPasswordHasher hasher = new BCryptPasswordHasher();

    @Test
    void hashesAndVerifiesTheSamePassword() {
        String rawPassword = "correct horse battery staple";

        String hash = hasher.hash(rawPassword);

        assertNotEquals(rawPassword, hash);
        assertTrue(hash.startsWith("$2a$12$"), "Unexpected BCrypt cost: " + hash);
        assertTrue(hasher.verify(rawPassword, hash));
    }

    @Test
    void rejectsWrongPasswordAndMalformedHash() {
        String hash = hasher.hash("correct horse battery staple");

        assertFalse(hasher.verify("wrong password", hash));
        assertFalse(hasher.verify("correct horse battery staple", "not-a-bcrypt-hash"));
        assertFalse(hasher.verify(null, hash));
        assertFalse(hasher.verify("correct horse battery staple", null));
    }

    @Test
    void rejectsPasswordLongerThanBcryptLimit() {
        String tooLong = "a".repeat(73);

        assertThrows(IllegalArgumentException.class, () -> hasher.hash(tooLong));
    }
}
