package com.kiwi.server.http;

import com.kiwi.server.dto.response.ApiResponse;
import com.kiwi.server.dto.response.HealthData;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;


/**
 * Liveness endpoint. Public by operational exception; all product endpoints
 * under /api remain protected by AuthFilter once authentication ships.
 */
public class HealthServlet extends BaseServlet {
    @Override
    protected void handleRequest(HttpServletRequest request, HttpServletResponse response)
            throws Exception {
        requireMethod(request, "GET");
        writeJson(response, 200, ApiResponse.ok(new HealthData("ok")));
    }
}
