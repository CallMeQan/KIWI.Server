package com.kiwi.server.dto;

import java.time.Instant;

public class AuthResponse {
    private long userId;
    private String username;
    private String token;
    private String tokenType;
    private Instant expiresAt;

    public AuthResponse() {
    }

    public AuthResponse(long userId, String username, String token, String tokenType,
                        Instant expiresAt) {
        this.userId = userId;
        this.username = username;
        this.token = token;
        this.tokenType = tokenType;
        this.expiresAt = expiresAt;
    }

    public long getUserId() {
        return userId;
    }

    public void setUserId(long userId) {
        this.userId = userId;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public String getTokenType() {
        return tokenType;
    }

    public void setTokenType(String tokenType) {
        this.tokenType = tokenType;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }
}
