package com.kiwi.server.service.auth;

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
    void everyCharacterOfALongPasswordCounts() {
        // 72 accented letters are 144 bytes; BCrypt alone would ignore the second half
        String password = "é".repeat(72);
        String hash = hasher.hash(password);

        assertTrue(hasher.verify(password, hash));
        assertFalse(hasher.verify("é".repeat(71) + "a", hash));
        assertFalse(hasher.verify("é".repeat(36), hash));
    }

    @Test
    void passwordsOfAccountsCreatedEarlierStillWork() {
        String oldHash = org.mindrot.jbcrypt.BCrypt.hashpw("old password é",
                org.mindrot.jbcrypt.BCrypt.gensalt(4));

        assertTrue(hasher.verify("old password é", oldHash));
    }

    @Test
    void theShortenedFormIsNotAcceptedAsThePassword() {
        String password = "é".repeat(50);
        String hash = hasher.hash(password);
        String shortened = "sha256:" + com.kiwi.server.service.delivery.TokenHasher.hash(password);

        assertFalse(hasher.verify(shortened, hash));
    }
}
