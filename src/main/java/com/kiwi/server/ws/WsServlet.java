package com.kiwi.server.ws;

import com.kiwi.server.auth.AuthService;
import com.kiwi.server.auth.records.AuthenticatedUser;
import com.kiwi.server.http.BaseServlet;
import com.kiwi.server.service.MessageService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.eclipse.jetty.ee10.websocket.server.JettyServerUpgradeRequest;
import org.eclipse.jetty.ee10.websocket.server.JettyServerUpgradeResponse;
import org.eclipse.jetty.ee10.websocket.server.JettyWebSocketCreator;

import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plain HTTP requests to /ws get 426. The Jetty upgrade filter handles real
 * WebSocket upgrades before this servlet.
 */
public final class WsServlet extends BaseServlet {
    private static final Logger logger = LoggerFactory.getLogger(WsServlet.class);

    private final AuthService authService;
    private final MessageService messageService;
    private final WsSessionRegistry registry;

    public WsServlet(AuthService authService, MessageService messageService,
                     WsSessionRegistry registry) {
        this.authService = Objects.requireNonNull(authService, "authService");
        this.messageService = Objects.requireNonNull(messageService, "messageService");
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    public JettyWebSocketCreator creator() {
        return (JettyServerUpgradeRequest request, JettyServerUpgradeResponse response) -> {
            HttpServletRequest httpRequest = request.getHttpServletRequest();
            String token = httpRequest.getParameter("token");
            AuthenticatedUser user = null;
            if (token != null && !token.isBlank()) {
                try {
                    user = authService.authenticate(token);
                } catch (RuntimeException e) {
                    logger.info("WebSocket upgrade rejected");
                }
            }
            return new ChatWebSocket(authService, messageService, registry, user, token);
        };
    }

    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res) {
        res.setStatus(426);
        res.setHeader("Upgrade", "websocket");
        res.setHeader("Connection", "Upgrade");
    }
}
