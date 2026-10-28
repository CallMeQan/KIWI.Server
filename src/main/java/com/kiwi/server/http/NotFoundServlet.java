package com.kiwi.server.http;

import com.kiwi.server.dto.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Catch-all route. Keeps unknown paths inside the JSON envelope.
 */
public class NotFoundServlet extends BaseServlet {
    private static final Logger logger = LoggerFactory.getLogger(NotFoundServlet.class);

    @Override
    protected void handleRequest(HttpServletRequest request, HttpServletResponse response)
            throws Exception {
        logger.debug("Not found {} {}", request.getMethod(), request.getRequestURI());
        writeJson(response, 404, ApiResponse.error("Not found"));
    }
}
