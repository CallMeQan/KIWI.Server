package com.kiwi.server.service.delivery;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenHasherTest {
    @Test
    void hashesExactUtf8InputAsLowercaseHex() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                TokenHasher.hash("abc"));
        assertEquals(64, TokenHasher.hash("abc").length());
        assertEquals(TokenHasher.hash("abc"), TokenHasher.hash("abc"));
        assertTrue(TokenHasher.hash("abc").matches("^[0-9a-f]{64}$"));
    }

    @Test
    void nullTokenIsRejected() {
        assertThrows(NullPointerException.class, () -> TokenHasher.hash(null));
    }

    @Test
    void acceptsOnlyExactGeneratedTokenShape() {
        assertTrue(TokenHasher.isWellFormed("A".repeat(43)));
        assertTrue(TokenHasher.isWellFormed("aZ0_-".repeat(8) + "aZ0"));

        assertFalse(TokenHasher.isWellFormed(null));
        assertFalse(TokenHasher.isWellFormed(""));
        assertFalse(TokenHasher.isWellFormed("A".repeat(42)));
        assertFalse(TokenHasher.isWellFormed("A".repeat(44)));
        assertFalse(TokenHasher.isWellFormed("A".repeat(42) + "="));
        assertFalse(TokenHasher.isWellFormed("A".repeat(42) + "+"));
        assertFalse(TokenHasher.isWellFormed("A".repeat(42) + "/"));
        assertFalse(TokenHasher.isWellFormed("A".repeat(42) + " "));
    }
}
