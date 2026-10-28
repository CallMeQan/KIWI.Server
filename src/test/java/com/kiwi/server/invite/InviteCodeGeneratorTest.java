package com.kiwi.server.invite;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InviteCodeGeneratorTest {
    @Test
    void generatesTwelveCrockfordBase32Characters() {
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            String code = InviteCodeGenerator.generate();
            assertEquals(InviteCodeGenerator.CODE_CHARS, code.length());
            assertTrue(InviteCodeGenerator.hasValidShape(code));
            assertFalse(code.contains("I"));
            assertFalse(code.contains("L"));
            assertFalse(code.contains("O"));
            assertFalse(code.contains("U"));
            codes.add(code);
        }
        assertTrue(codes.size() > 95);
    }

    @Test
    void normalizesCaseHyphensAndWhitespace() {
        assertEquals("ABCDEFGHJKM",
                InviteCodeGenerator.normalize(" ab-cd ef gh jk m "));
        assertThrows(IllegalArgumentException.class,
                () -> InviteCodeGenerator.normalize("  "));
    }

    @Test
    void hashesNormalizedCodeToLowercaseHex() {
        String hash = InviteCodeGenerator.hash("ABCDEFGHJKM");
        assertEquals(64, hash.length());
        assertEquals(hash.toLowerCase(), hash);
        assertTrue(hash.matches("^[0-9a-f]{64}$"));
        assertEquals(hash, InviteCodeGenerator.hash("ABCDEFGHJKM"));
        assertNotEquals(hash, InviteCodeGenerator.hash("ABCDEFGHJKN"));
    }
}
