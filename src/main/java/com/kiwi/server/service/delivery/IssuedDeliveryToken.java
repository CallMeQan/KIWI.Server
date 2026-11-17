package com.kiwi.server.service.delivery;

import java.time.Instant;

/**
 * A freshly minted delivery token. The raw value is returned to the caller once
 * and is never stored by the server.
 *
 * <p>This is an internal value holder, not an API-facing model.</p>
 */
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
