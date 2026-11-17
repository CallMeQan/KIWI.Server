package com.kiwi.server.service.auth;

import java.util.UUID;

/**
 * Called after a session is revoked or logged out. Implementations must be
 * best-effort and must not block the auth path.
 */
public interface AuthSessionListener {
    AuthSessionListener NOOP = (userId, sessionId) -> {
    };

    void onSessionRevoked(long userId, UUID sessionId);
}
