package com.kiwi.server.dto;

import java.time.Instant;

public record KeyBundleResponse(
        long userId,
        String identityKey,
        String signedPreKey,
        String preKeySignature,
        Instant updatedAt
) {

    public long getUserId() {
        return userId;
    }

    public String getIdentityKey() {
        return identityKey;
    }

    public String getSignedPreKey() {
        return signedPreKey;
    }

    public String getPreKeySignature() {
        return preKeySignature;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
