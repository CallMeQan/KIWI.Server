package com.kiwi.server.model;

import java.time.Instant;

/**
 * Public key material for one user. Every key value is opaque to the server:
 * it is stored and returned exactly as submitted.
 */
public class KeyBundle {
    private long userId;
    private String encryptionPublicKey;
    private String identitySigningPublicKey;
    private Instant updatedAt;

    public long getUserId() {
        return userId;
    }

    public void setUserId(long userId) {
        this.userId = userId;
    }

    public String getEncryptionPublicKey() {
        return encryptionPublicKey;
    }

    public void setEncryptionPublicKey(String encryptionPublicKey) {
        this.encryptionPublicKey = encryptionPublicKey;
    }

    public String getIdentitySigningPublicKey() {
        return identitySigningPublicKey;
    }

    public void setIdentitySigningPublicKey(String identitySigningPublicKey) {
        this.identitySigningPublicKey = identitySigningPublicKey;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
