package com.kiwi.server.dto;

public record RegisterRequest(String username, String password,
                              String encryptionPublicKey,
                              String identitySigningPublicKey) {
    public String getUsername() {
        return username;
    }

    public String getPassword() {
        return password;
    }

    public String getEncryptionPublicKey() {
        return encryptionPublicKey;
    }

    public String getIdentitySigningPublicKey() {
        return identitySigningPublicKey;
    }
}
