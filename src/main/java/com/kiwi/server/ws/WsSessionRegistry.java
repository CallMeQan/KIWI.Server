package com.kiwi.server.ws;

import com.kiwi.server.auth.AuthSessionListener;
import com.kiwi.server.dto.WsEnvelope;
import com.kiwi.server.model.Message;
import com.kiwi.server.service.ConversationEventPublisher;
import com.kiwi.server.service.MessageEventPublisher;
import com.kiwi.server.util.JsonUtil;
import org.eclipse.jetty.websocket.api.Callback;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tracks live sockets and fans out best-effort realtime events. No payload is
 * ever logged.
 */
public final class WsSessionRegistry implements MessageEventPublisher,
        ConversationEventPublisher, AuthSessionListener {
    private static final Logger logger = LoggerFactory.getLogger(WsSessionRegistry.class);
    private static final int POLICY_VIOLATION = 1008;

    private final ConcurrentHashMap<Long, Set<WsSession>> byUser =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Set<WsSession>> bySessionId =
            new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "kiwi-ws-expiry");
                thread.setDaemon(true);
                return thread;
            });

    public void register(WsSession session) {
        byUser.computeIfAbsent(session.userId(),
                ignored -> ConcurrentHashMap.newKeySet()).add(session);
        bySessionId.computeIfAbsent(session.sessionId(),
                ignored -> ConcurrentHashMap.newKeySet()).add(session);
        scheduleExpiry(session);
        logger.debug("WebSocket registered userId={}", session.userId());
    }

    public void unregister(WsSession session) {
        remove(session);
        logger.debug("WebSocket unregistered userId={}", session.userId());
    }

    private void remove(WsSession session) {
        session.cancelExpiry();
        Set<WsSession> userSessions = byUser.get(session.userId());
        if (userSessions != null) {
            userSessions.remove(session);
            if (userSessions.isEmpty()) {
                byUser.remove(session.userId(), userSessions);
            }
        }
        Set<WsSession> sessionSessions = bySessionId.get(session.sessionId());
        if (sessionSessions != null) {
            sessionSessions.remove(session);
            if (sessionSessions.isEmpty()) {
                bySessionId.remove(session.sessionId(), sessionSessions);
            }
        }
    }

    private void scheduleExpiry(WsSession session) {
        Instant expiresAt = session.expiresAt();
        if (expiresAt == null) {
            return;
        }
        long delayMillis = Math.max(0L,
                Duration.between(Instant.now(), expiresAt).toMillis());
        ScheduledFuture<?> task = scheduler.schedule(
                () -> closeSession(session.sessionId(), POLICY_VIOLATION),
                delayMillis, TimeUnit.MILLISECONDS);
        session.setExpiryTask(task);
    }

    @Override
    public void messageCreated(long conversationId, Collection<Long> memberIds,
                               long senderUserId, UUID senderConnectionId,
                               Message message) {
        WsEnvelope envelope = WsEnvelope.message(message);
        Collection<Long> recipients = message.getRecipientId() == null
                ? memberIds
                : List.of(message.getRecipientId());
        for (long memberId : recipients) {
            Set<WsSession> sessions = byUser.get(memberId);
            if (sessions == null) {
                continue;
            }
            for (WsSession session : sessions) {
                if (senderConnectionId != null
                        && senderConnectionId.equals(session.connectionId())) {
                    continue;
                }
                send(session, envelope);
            }
        }
    }

    @Override
    public void conversationChanged(long conversationId, Collection<Long> memberIds,
                                    String reason, long epoch, Long affectedUserId) {
        WsEnvelope envelope = WsEnvelope.changed(conversationId, memberIds, reason,
                epoch, affectedUserId);
        sendToUsers(memberIds, envelope);
    }

    @Override
    public void conversationRemoved(long conversationId, long userId, String reason,
                                    long epoch) {
        WsEnvelope envelope = WsEnvelope.removed(conversationId, userId, reason, epoch);
        sendToUsers(List.of(userId), envelope);
    }

    @Override
    public void conversationDeleted(long conversationId, Collection<Long> memberIds) {
        WsEnvelope envelope = WsEnvelope.deleted(conversationId);
        sendToUsers(memberIds, envelope);
    }

    @Override
    public void onSessionRevoked(long userId, UUID sessionId) {
        closeSession(sessionId, POLICY_VIOLATION);
    }

    public void closeSession(UUID sessionId, int statusCode) {
        Set<WsSession> sessions = bySessionId.get(sessionId);
        if (sessions == null) {
            return;
        }
        for (WsSession session : new ArrayList<>(sessions)) {
            remove(session);
            session.close(statusCode, "Session ended");
            logger.debug("Closed WebSocket userId={}", session.userId());
        }
    }

    public void closeAll() {
        for (Set<WsSession> sessions : new ArrayList<>(byUser.values())) {
            for (WsSession session : new ArrayList<>(sessions)) {
                remove(session);
                session.close(POLICY_VIOLATION, "Server stopping");
            }
        }
        scheduler.shutdownNow();
    }

    private void sendToUsers(Collection<Long> userIds, WsEnvelope envelope) {
        for (long userId : userIds) {
            Set<WsSession> sessions = byUser.get(userId);
            if (sessions == null) {
                continue;
            }
            for (WsSession session : sessions) {
                send(session, envelope);
            }
        }
    }

    void send(WsSession session, WsEnvelope envelope) {
        if (!session.session().isOpen()) {
            remove(session);
            return;
        }
        String json = JsonUtil.GSON_COMPACT.toJson(envelope);
        synchronized (session.sendLock()) {
            session.session().sendText(json, Callback.from(
                    () -> {
                    },
                    failure -> {
                        logger.debug("WebSocket send failed userId={} error={}",
                                session.userId(), failure.getClass().getSimpleName());
                        remove(session);
                    }));
        }
    }
}
