package com.kiwi.server.service.invite;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InviteCodeGeneratorTest {
    @Test
    void generatesValidTwelveCharacterCodes() {
        for (int i = 0; i < 1_000; i++) {
            String code = InviteCodeGenerator.generate();
            assertEquals(12, code.length());
            assertTrue(InviteCodeGenerator.hasValidShape(code));
        }
    }

    @Test
    void normalizesHyphensWhitespaceAndCase() {
        assertEquals("7Q4M2X9TAB3C",
                InviteCodeGenerator.normalize(" 7q4m-2x9 tab3c "));
    }

    @Test
    void hashIsLowercaseSha256OfNormalizedCode() {
        assertEquals("ef8d2f565d2fb9dbd5afd366b69dc5c3c73b28fb434e1704a6660e9b61c648c3",
                InviteCodeGenerator.hash("ABCDEFGH1234"));
    }

    @Test
    void rejectsWrongShapeAndAmbiguousLetters() {
        assertFalse(InviteCodeGenerator.hasValidShape("7Q4M2X9TAB3"));
        assertFalse(InviteCodeGenerator.hasValidShape("7Q4M2X9TAB3I"));
    }
}
