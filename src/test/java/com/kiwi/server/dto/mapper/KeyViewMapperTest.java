package com.kiwi.server.dto.mapper;

import com.kiwi.server.dto.response.KeyBundleResponse;
import com.kiwi.server.model.KeyBundle;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KeyViewMapperTest {
    @Test
    void mapsEveryValueVerbatim() {
        Instant updatedAt = Instant.parse("2026-10-27T12:00:00Z");
        KeyBundle bundle = new KeyBundle();
        bundle.setUserId(7L);
        bundle.setEncryptionPublicKey("  encryption  ");
        bundle.setIdentitySigningPublicKey("signing\nvalue");
        bundle.setUpdatedAt(updatedAt);

        KeyBundleResponse response = KeyViewMapper.toResponse(bundle);

        assertEquals(7L, response.getUserId());
        assertEquals("  encryption  ", response.getEncryptionPublicKey());
        assertEquals("signing\nvalue", response.getIdentitySigningPublicKey());
        assertEquals(updatedAt, response.getUpdatedAt());
    }
}
