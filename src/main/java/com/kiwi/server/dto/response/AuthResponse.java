package com.kiwi.server.dto.response;

import java.time.Instant;

public final class AuthResponse {
    private final long userId;
    private final String username;
    private final String token;
    private final String tokenType;
    private final Instant expiresAt;

    public AuthResponse(long userId, String username, String token, String tokenType, Instant expiresAt) {
        this.userId = userId;
        this.username = username;
        this.token = token;
        this.tokenType = tokenType;
        this.expiresAt = expiresAt;
    }


    public long getUserId() {return userId;}
    public String getUsername() {return username;}
    public String getToken() {return token;}
    public String getTokenType() {return tokenType;}
    public Instant getExpiresAt() {return expiresAt;}
}