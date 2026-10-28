package com.kiwi.server.auth.records;

import java.time.Instant;
import java.util.UUID;

public record AuthenticatedUser(long userId, String username, UUID sessionId,
                                Instant expiresAt) {
    public AuthenticatedUser(long userId, String username, UUID sessionId) {
        this(userId, username, sessionId, null);
    }
}
