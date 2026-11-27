package com.kiwi.server.service.delivery;

import java.time.Instant;

public final class IssuedDeliveryToken {
    private final String token;
    private final Instant expiresAt;

    public IssuedDeliveryToken(String token, Instant expiresAt) {
        this.token = token;
        this.expiresAt = expiresAt;
    }

    public String getToken() {
        return token;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
