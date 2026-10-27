package com.kiwi.server.auth;

import com.kiwi.server.auth.records.AuthenticatedUser;
import com.kiwi.server.exception.GlobalExceptionHandler;
import com.kiwi.server.exception.UnauthorizedException;
import com.kiwi.server.util.HttpUtil;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Requires a valid bearer token for every /api/* route except the public
 * health and credential endpoints. Authentication fails closed.
 */
public final class AuthFilter implements Filter {
    private static final Logger logger = Logger.getLogger(AuthFilter.class.getName());

    public static final String ATTRIBUTE_USER_ID = "authUserId";
    public static final String ATTRIBUTE_USERNAME = "authUsername";
    public static final String ATTRIBUTE_SESSION_ID = "authSessionId";

    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/api/health",
            "/api/auth/register",
            "/api/auth/login");

    private final AuthService authService;

    public AuthFilter(AuthService authService) {
        this.authService = Objects.requireNonNull(authService, "authService");
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse res = (HttpServletResponse) response;

        if ("OPTIONS".equalsIgnoreCase(req.getMethod()) || isPublic(req)) {
            logger.fine(() -> "Public route " + req.getMethod() + " "
                    + req.getRequestURI());
            chain.doFilter(request, response);
            return;
        }

        String token = HttpUtil.extractBearerToken(req);
        if (token == null) {
            logger.info(() -> "Unauthorized request without bearer token: "
                    + req.getMethod() + " " + req.getRequestURI());
            GlobalExceptionHandler.write(res,
                    new UnauthorizedException("Authentication required"));
            return;
        }

        AuthenticatedUser user;
        try {
            user = authService.authenticate(token);
        } catch (RuntimeException e) {
            logger.info(() -> "Rejected bearer authentication for "
                    + req.getMethod() + " " + req.getRequestURI());
            logger.fine(() -> "Bearer failure: " + e.getClass().getSimpleName());
            GlobalExceptionHandler.write(res, e);
            return;
        }

        req.setAttribute(ATTRIBUTE_USER_ID, user.userId());
        req.setAttribute(ATTRIBUTE_USERNAME, user.username());
        req.setAttribute(ATTRIBUTE_SESSION_ID, user.sessionId());
        logger.fine(() -> "Authenticated request " + req.getMethod() + " "
                + req.getRequestURI() + " userId=" + user.userId());
        chain.doFilter(request, response);
    }

    private static boolean isPublic(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        return PUBLIC_PATHS.contains(path);
    }
}
