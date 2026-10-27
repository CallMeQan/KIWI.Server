package com.kiwi.server.model;

import java.time.Instant;

/**
 * Public key material for one user. Every key value is opaque to the server:
 * it is stored and returned exactly as submitted.
 */
public class KeyBundle {
    private long userId;
    private String identityKey;
    private String signedPreKey;
    private String preKeySignature;
    private Instant updatedAt;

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
