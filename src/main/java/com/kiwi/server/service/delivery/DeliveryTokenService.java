package com.kiwi.server.service.delivery;

import java.time.Instant;

/**
 * Single-use upload credentials. No user identity is associated with a token.
 */
public interface DeliveryTokenService {
    IssuedDeliveryToken issue();

    /**
     * Atomically consumes a raw token.
     *
     * @return {@code true} only for the first valid consumer
     */
    boolean consume(String rawToken);

    /**
     * Deletes tokens whose expiry is before {@code cutoff}.
     */
    int deleteExpired(Instant cutoff);
}
