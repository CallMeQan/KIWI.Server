package com.kiwi.server.dto;

import java.time.Instant;

public record AuthResponse(
        long userId,
        String username,
        String token,
        String tokenType,
        Instant expiresAt
) {

    public long getUserId() {return userId;}
    public String getUsername() {return username;}
    public String getToken() {return token;}
    public String getTokenType() {return tokenType;}
    public Instant getExpiresAt() {return expiresAt;}
}