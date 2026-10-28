package com.kiwi.server.dto;

import java.time.Instant;

/**
 * Public key bundle response. Values are returned exactly as stored.
 */
public class KeyBundleResponse {
    private long userId;
    private String identityKey;
    private String signedPreKey;
    private String preKeySignature;
    private Instant updatedAt;

    public KeyBundleResponse() {
    }

    public KeyBundleResponse(long userId, String identityKey, String signedPreKey,
                             String preKeySignature, Instant updatedAt) {
        this.userId = userId;
        this.identityKey = identityKey;
        this.signedPreKey = signedPreKey;
        this.preKeySignature = preKeySignature;
        this.updatedAt = updatedAt;
    }

    public long getUserId() {
        return userId;
    }

    public void setUserId(long userId) {
        this.userId = userId;
    }

    public String getIdentityKey() {
        return identityKey;
    }

    public void setIdentityKey(String identityKey) {
        this.identityKey = identityKey;
    }

    public String getSignedPreKey() {
        return signedPreKey;
    }

    public void setSignedPreKey(String signedPreKey) {
        this.signedPreKey = signedPreKey;
    }

    public String getPreKeySignature() {
        return preKeySignature;
    }

    public void setPreKeySignature(String preKeySignature) {
        this.preKeySignature = preKeySignature;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
