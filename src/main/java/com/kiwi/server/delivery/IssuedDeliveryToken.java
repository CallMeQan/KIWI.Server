package com.kiwi.server.delivery;

import java.time.Instant;

/**
 * A freshly minted delivery token. The raw value is returned to the caller once
 * and is never stored by the server.
 *
 * <p>This is an internal value holder, not an API-facing model.</p>
 */
public record IssuedDeliveryToken(String token, Instant expiresAt) {
}
