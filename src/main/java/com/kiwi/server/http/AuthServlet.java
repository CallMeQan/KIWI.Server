package com.kiwi.server.http;

import com.kiwi.server.exception.MethodNotAllowedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class AuthServlet extends BaseServlet {
    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        throw new MethodNotAllowedException("POST");
    }
}
