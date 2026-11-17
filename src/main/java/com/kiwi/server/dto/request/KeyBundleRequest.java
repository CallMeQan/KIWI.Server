package com.kiwi.server.dto.request;

/**
 * Key bundle upload body. Values are opaque and are never normalized.
 */
public class KeyBundleRequest {
    private String encryptionPublicKey;
    private String identitySigningPublicKey;

    public KeyBundleRequest() {
    }

    public KeyBundleRequest(String encryptionPublicKey, String identitySigningPublicKey) {
        this.encryptionPublicKey = encryptionPublicKey;
        this.identitySigningPublicKey = identitySigningPublicKey;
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
}
