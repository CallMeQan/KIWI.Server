package com.kiwi.server.http;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.logging.Logger;

public class WebSocketServlet extends BaseServlet {
    private static final Logger logger = Logger.getLogger(WebSocketServlet.class.getName());

    /**
     * WebSocket routing is not implemented yet.
     */
    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        logger.fine(() -> "WebSocket endpoint not implemented: " + req.getRequestURI());
    }
}
