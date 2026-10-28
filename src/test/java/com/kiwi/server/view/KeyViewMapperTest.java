package com.kiwi.server.view;

import com.kiwi.server.dto.KeyBundleResponse;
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
        bundle.setIdentityKey("  identity  ");
        bundle.setSignedPreKey("signed+/=");
        bundle.setPreKeySignature("signature\nvalue");
        bundle.setUpdatedAt(updatedAt);

        KeyBundleResponse response = KeyViewMapper.toResponse(bundle);

        assertEquals(7L, response.getUserId());
        assertEquals("  identity  ", response.getIdentityKey());
        assertEquals("signed+/=", response.getSignedPreKey());
        assertEquals("signature\nvalue", response.getPreKeySignature());
        assertEquals(updatedAt, response.getUpdatedAt());
    }
}
