package com.kiwi.server.http;

import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.dto.HealthData;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.logging.Logger;

/**
 * Liveness endpoint. Public by operational exception; all product endpoints
 * under /api remain protected by AuthFilter once authentication ships.
 */
public class HealthServlet extends BaseServlet {
    private static final Logger logger = Logger.getLogger(HealthServlet.class.getName());

    @Override
    protected void handleRequest(HttpServletRequest request, HttpServletResponse response)
            throws Exception {
        requireMethod(request, "GET");
        logger.fine("Health check");
        writeJson(response, 200, ApiResponse.ok(new HealthData("ok")));
    }
}
