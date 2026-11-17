package com.kiwi.server.ws;

import com.kiwi.server.model.MessageType;
import com.google.gson.JsonParseException;
import com.kiwi.server.auth.AuthService;
import com.kiwi.server.auth.records.AuthenticatedUser;
import com.kiwi.server.dto.WsEnvelope;
import com.kiwi.server.exception.ApiException;
import com.kiwi.server.service.MessageService;
import com.kiwi.server.service.SendMessageCommand;
import com.kiwi.server.util.JsonUtil;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;

import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One authenticated WebSocket connection. Payloads are relayed unchanged.
 */
public final class ChatWebSocket implements Session.Listener.AutoDemanding {
    private static final Logger logger = LoggerFactory.getLogger(ChatWebSocket.class);
    private static final int POLICY_VIOLATION = 1008;

    private final AuthService authService;
    private final MessageService messageService;
    private final WsSessionRegistry registry;
    private final AuthenticatedUser user;
    private final String token;
    private WsSession wsSession;

    ChatWebSocket(AuthService authService, MessageService messageService,
                  WsSessionRegistry registry, AuthenticatedUser user, String token) {
        this.authService = Objects.requireNonNull(authService, "authService");
        this.messageService = Objects.requireNonNull(messageService, "messageService");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.user = user;
        this.token = token;
    }

    @Override
    public void onWebSocketOpen(Session session) {
        if (user == null) {
            session.close(POLICY_VIOLATION, "Authentication required", Callback.NOOP);
            return;
        }
        wsSession = new WsSession(session, user.userId(), user.sessionId(), token,
                user.expiresAt());
        registry.register(wsSession);
    }

    @Override
    public void onWebSocketText(String text) {
        if (wsSession == null || !wsSession.session().isOpen()) {
            return;
        }

        WsEnvelope envelope;
        try {
            envelope = JsonUtil.GSON.fromJson(text, WsEnvelope.class);
        } catch (JsonParseException e) {
            registry.send(wsSession, WsEnvelope.error("Malformed envelope", null));
            return;
        }
        if (envelope == null || envelope.getType() == null) {
            registry.send(wsSession, WsEnvelope.error("Missing envelope type", null));
            return;
        }

        switch (envelope.getType()) {
            case "PING" -> registry.send(wsSession, WsEnvelope.pong());
            case "MESSAGE" -> handleMessage(envelope);
            default -> registry.send(wsSession,
                    WsEnvelope.error("Unsupported envelope type", envelope.getClientMsgId()));
        }
    }

    private void handleMessage(WsEnvelope envelope) {
        try {
            authService.authenticate(token);
        } catch (RuntimeException e) {
            logger.info("WebSocket session rejected userId={}", user.userId());
            closeSession();
            return;
        }

        if (envelope.getConversationId() == null) {
            registry.send(wsSession, WsEnvelope.error("conversationId is required",
                    envelope.getClientMsgId()));
            return;
        }

        try {
            var result = messageService.send(user.userId(), wsSession.connectionId(),
                    new SendMessageCommand(envelope.getConversationId(),
                            envelope.getCiphertext(), envelope.getIv(),
                            MessageType.fromWire(envelope.getMessageType()), envelope.getClientMsgId(),
                            envelope.getEpoch(), envelope.getRecipientId()));
            registry.send(wsSession, WsEnvelope.ack(result));
        } catch (ApiException e) {
            registry.send(wsSession, WsEnvelope.error(e.getMessage(),
                    envelope.getClientMsgId()));
        } catch (RuntimeException e) {
            logger.warn("WebSocket message failed userId={} error={}", user.userId(),
                    e.getClass().getSimpleName());
            registry.send(wsSession, WsEnvelope.error("Internal server error",
                    envelope.getClientMsgId()));
        }
    }

    private void closeSession() {
        if (wsSession != null) {
            registry.unregister(wsSession);
            wsSession.close(POLICY_VIOLATION, "Session ended");
            wsSession = null;
        }
    }

    @Override
    public void onWebSocketClose(int statusCode, String reason) {
        if (wsSession != null) {
            registry.unregister(wsSession);
            wsSession = null;
        }
    }

    @Override
    public void onWebSocketError(Throwable error) {
        logger.debug("WebSocket error userId={} error={}",
                user == null ? 0L : user.userId(), error.getClass().getSimpleName());
        if (wsSession != null) {
            registry.unregister(wsSession);
            wsSession = null;
        }
    }

}
