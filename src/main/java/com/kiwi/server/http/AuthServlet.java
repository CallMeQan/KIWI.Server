package com.kiwi.server.http;

import com.kiwi.server.auth.AuthFilter;
import com.kiwi.server.auth.AuthService;
import com.kiwi.server.auth.records.LoginResult;
import com.kiwi.server.auth.records.UserAccount;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * API routes for credentials and the current session. Expected failures are
 * converted to the standard JSON envelope by {@link BaseServlet}.
 */
public final class AuthServlet extends BaseServlet {
    private static final Logger logger = LoggerFactory.getLogger(AuthServlet.class);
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

        logger.debug("Auth route {} {}", req.getMethod(), path);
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
        LoginResult result = authService.register(body.getUsername(), body.getPassword(),
                body.getEncryptionPublicKey(), body.getIdentitySigningPublicKey());
        logger.info("Registered userId={}", result.user().getId());
        writeJson(res, 201, ApiResponse.ok(AuthViewMapper.toAuthResponse(result)));
    }

    private void login(HttpServletRequest req, HttpServletResponse res) throws Exception {
        requireMethod(req, "POST");
        LoginRequest body = readJson(req, LoginRequest.class);
        LoginResult result = authService.login(body.getUsername(), body.getPassword());
        logger.info("Login succeeded userId={}", result.user().getId());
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
        logger.info("Logout userId={}", userId);
        writeJson(res, 200, ApiResponse.ok(null));
    }

    private void me(HttpServletRequest req, HttpServletResponse res) throws Exception {
        requireMethod(req, "GET");
        UserAccount account = authService.getAccount(requireUserId(req));
        writeJson(res, 200, ApiResponse.ok(AuthViewMapper.toUserResponse(account)));
    }
}
