package com.kiwi.server.dto.response;

import java.time.Instant;

/**
 * Response body for a minted file upload token.
 */
public class DeliveryTokenResponse {
    private String token;
    private String tokenType;
    private Instant expiresAt;

    public DeliveryTokenResponse() {
    }

    public DeliveryTokenResponse(String token, String tokenType, Instant expiresAt) {
        this.token = token;
        this.tokenType = tokenType;
        this.expiresAt = expiresAt;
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
