package com.kiwi.server.dao;

import com.kiwi.server.model.AuthSession;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface AuthSessionDao {
    void insert(AuthSession session);

    Optional<AuthSession> findById(UUID sessionId);

    Optional<AuthSession> findActive(UUID sessionId, long userId);

    Optional<AuthSession> findActiveByUserId(long userId);

    int revokeAllActive(long userId, Instant revokedAt);

    boolean revoke(UUID sessionId, long userId, Instant revokedAt);

    int deleteExpired(Instant cutoff);
}
