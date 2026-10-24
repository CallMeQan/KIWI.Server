package com.callmeqan.websocket;

import com.callmeqan.model.WsMessage;
import com.callmeqan.utils.Json;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;

import java.time.Instant;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Simple JSON echo endpoint. The chat protocol can replace the echo behavior later
 * without changing the server wiring.
 */
public class WsEndpoint extends Session.Listener.AbstractAutoDemanding {
    private static final Logger logger = Logger.getLogger(WsEndpoint.class.getName());

    @Override
    public void onWebSocketOpen(Session session) {
        super.onWebSocketOpen(session);
        logger.info("WebSocket connected: " + session.getRemoteSocketAddress());
        send(new WsMessage("connected", "Welcome to the echo server", Instant.now()));
    }

    @Override
    public void onWebSocketText(String message) {
        send(new WsMessage("echo", message, Instant.now()));
    }

    @Override
    public void onWebSocketError(Throwable cause) {
        logger.log(Level.WARNING, "WebSocket error", cause);
    }

    @Override
    public void onWebSocketClose(int statusCode, String reason) {
        logger.info("WebSocket closed: " + statusCode + (reason == null ? "" : " " + reason));
    }

    private void send(WsMessage message) {
        Session session = getSession();
        if (session == null || !session.isOpen()) {
            return;
        }

        session.sendText(Json.GSON.toJson(message), Callback.from(
                () -> {
                },
                failure -> logger.log(Level.WARNING, "Failed to send WebSocket message", failure)
        ));
    }
}
