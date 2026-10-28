package com.kiwi.server.http;

import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.dto.HealthData;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Liveness endpoint. Public by operational exception; all product endpoints
 * under /api remain protected by AuthFilter once authentication ships.
 */
public class HealthServlet extends BaseServlet {
    private static final Logger logger = LoggerFactory.getLogger(HealthServlet.class);

    @Override
    protected void handleRequest(HttpServletRequest request, HttpServletResponse response)
            throws Exception {
        requireMethod(request, "GET");
        logger.debug("Health check");
        writeJson(response, 200, ApiResponse.ok(new HealthData("ok")));
    }
}
