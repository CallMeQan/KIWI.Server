package com.kiwi.server.dto.response;

import java.time.Instant;

/**
 * Public key bundle response. Values are returned exactly as stored.
 */
public class KeyBundleResponse {
    private long userId;
    private String encryptionPublicKey;
    private String identitySigningPublicKey;
    private Instant updatedAt;

    public KeyBundleResponse() {
    }

    public KeyBundleResponse(long userId, String encryptionPublicKey,
                             String identitySigningPublicKey, Instant updatedAt) {
        this.userId = userId;
        this.encryptionPublicKey = encryptionPublicKey;
        this.identitySigningPublicKey = identitySigningPublicKey;
        this.updatedAt = updatedAt;
    }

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
