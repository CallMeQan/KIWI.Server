package com.kiwi.server.http;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class WebSocketServlet extends BaseServlet {
    private static final Logger logger = LoggerFactory.getLogger(WebSocketServlet.class);

    /**
     * WebSocket routing is not implemented yet.
     */
    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        logger.debug("WebSocket endpoint not implemented: {}", req.getRequestURI());
    }
}
