package com.kiwi.server.dao;

import java.time.Instant;

public interface DeliveryTokenDao {
    void insert(String tokenHash, Instant issuedAt, Instant expiresAt);

    boolean consume(String tokenHash);

    int deleteExpired(Instant cutoff);
}
