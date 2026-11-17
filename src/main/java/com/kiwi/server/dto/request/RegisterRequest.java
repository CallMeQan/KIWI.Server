package com.kiwi.server.dto.request;

public final class RegisterRequest {
    private final String username;
    private final String password;
    private final String encryptionPublicKey;
    private final String identitySigningPublicKey;

    public RegisterRequest(String username, String password, String encryptionPublicKey, String identitySigningPublicKey) {
        this.username = username;
        this.password = password;
        this.encryptionPublicKey = encryptionPublicKey;
        this.identitySigningPublicKey = identitySigningPublicKey;
    }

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
