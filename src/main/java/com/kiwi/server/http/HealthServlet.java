package com.kiwi.server.http;

import com.kiwi.server.dto.response.ApiResponse;
import com.kiwi.server.dto.response.HealthData;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class HealthServlet extends BaseServlet {
    @Override
    protected void handleRequest(HttpServletRequest request, HttpServletResponse response)
            throws Exception {
        requireMethod(request, "GET");
        writeJson(response, 200, ApiResponse.ok(new HealthData("ok")));
    }
}
