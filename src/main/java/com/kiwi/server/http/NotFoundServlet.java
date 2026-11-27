package com.kiwi.server.http;

import com.kiwi.server.dto.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class NotFoundServlet extends BaseServlet {
    @Override
    protected void handleRequest(HttpServletRequest request, HttpServletResponse response)
            throws Exception {
        writeJson(response, 404, ApiResponse.error("Not found"));
    }
}
