package com.kiwi.server.service.auth;

import java.util.UUID;

public interface AuthSessionListener {
    AuthSessionListener NOOP = (userId, sessionId) -> {
    };

    void onSessionRevoked(long userId, UUID sessionId);
}
