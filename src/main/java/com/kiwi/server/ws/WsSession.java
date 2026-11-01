package com.kiwi.server.ws;

import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;

/**
 * A registered WebSocket connection. The raw token is held in memory only so
 * inbound frames can be re-authenticated; it is never logged.
 */
final class WsSession {
    private final Session session;
    private final UUID connectionId = UUID.randomUUID();
    private final long userId;
    private final UUID sessionId;
    private final String token;
    private final Instant expiresAt;
    private final Object sendLock = new Object();
    private ScheduledFuture<?> expiryTask;

    WsSession(Session session, long userId, UUID sessionId, String token,
              Instant expiresAt) {
        this.session = session;
        this.userId = userId;
        this.sessionId = sessionId;
        this.token = token;
        this.expiresAt = expiresAt;
    }

    Session session() {
        return session;
    }

    /**
     * Unique per socket. Two sockets may share one login session, so this is the
     * identity used to exclude the submitting socket from a push.
     */
    UUID connectionId() {
        return connectionId;
    }

    long userId() {
        return userId;
    }

    UUID sessionId() {
        return sessionId;
    }

    String token() {
        return token;
    }

    Instant expiresAt() {
        return expiresAt;
    }

    Object sendLock() {
        return sendLock;
    }

    void setExpiryTask(ScheduledFuture<?> expiryTask) {
        this.expiryTask = expiryTask;
    }

    void cancelExpiry() {
        if (expiryTask != null) {
            expiryTask.cancel(false);
        }
    }

    void close(int statusCode, String reason) {
        if (session.isOpen()) {
            session.close(statusCode, reason, Callback.NOOP);
        }
    }
}
