package com.kiwi.server.http;

import com.kiwi.server.auth.AuthFilter;
import com.kiwi.server.auth.AuthService;
import com.kiwi.server.auth.LoginResult;
import com.kiwi.server.auth.UserAccount;
import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.dto.LoginRequest;
import com.kiwi.server.dto.RegisterRequest;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.UnauthorizedException;
import com.kiwi.server.view.AuthViewMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Objects;
import java.util.UUID;

/**
 * API routes for credentials and the current session. Expected failures are
 * converted to the standard JSON envelope by {@link BaseServlet}.
 */
public final class AuthServlet extends BaseServlet {
    private static final String REGISTER_PATH = "/register";
    private static final String LOGIN_PATH = "/login";
    private static final String LOGOUT_PATH = "/logout";
    private static final String ME_PATH = "/me";

    private final AuthService authService;

    public AuthServlet(AuthService authService) {
        this.authService = Objects.requireNonNull(authService, "authService");
    }

    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        String path = req.getPathInfo();
        if (path == null) {
            throw new NotFoundException("Not found");
        }

        switch (path) {
            case REGISTER_PATH -> register(req, res);
            case LOGIN_PATH -> login(req, res);
            case LOGOUT_PATH -> logout(req, res);
            case ME_PATH -> me(req, res);
            default -> throw new NotFoundException("Not found");
        }
    }

    private void register(HttpServletRequest req, HttpServletResponse res) throws Exception {
        requireMethod(req, "POST");
        RegisterRequest body = readJson(req, RegisterRequest.class);
        UserAccount account = authService.register(body.getUsername(), body.getPassword());
        writeJson(res, 201, ApiResponse.ok(AuthViewMapper.toUserResponse(account)));
    }

    private void login(HttpServletRequest req, HttpServletResponse res) throws Exception {
        requireMethod(req, "POST");
        LoginRequest body = readJson(req, LoginRequest.class);
        LoginResult result = authService.login(body.getUsername(), body.getPassword());
        writeJson(res, 200, ApiResponse.ok(AuthViewMapper.toAuthResponse(result)));
    }

    private void logout(HttpServletRequest req, HttpServletResponse res) throws Exception {
        requireMethod(req, "POST");
        long userId = requireUserId(req);
        UUID sessionId = (UUID) req.getAttribute(AuthFilter.ATTRIBUTE_SESSION_ID);
        if (sessionId == null) {
            throw new UnauthorizedException("Authentication required");
        }
        authService.logout(userId, sessionId);
        writeJson(res, 200, ApiResponse.ok(null));
    }

    private void me(HttpServletRequest req, HttpServletResponse res) throws Exception {
        requireMethod(req, "GET");
        UserAccount account = authService.getAccount(requireUserId(req));
        writeJson(res, 200, ApiResponse.ok(AuthViewMapper.toUserResponse(account)));
    }

    private static long requireUserId(HttpServletRequest req) {
        Object value = req.getAttribute(AuthFilter.ATTRIBUTE_USER_ID);
        if (value instanceof Number number) {
            return number.longValue();
        }
        throw new UnauthorizedException("Authentication required");
    }
}
