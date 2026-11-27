package com.kiwi.server.http;

import com.kiwi.server.service.auth.AuthService;
import com.kiwi.server.service.auth.AuthenticatedUser;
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
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AuthFilter implements Filter {
    private static final Logger logger = LoggerFactory.getLogger(AuthFilter.class);

    public static final String ATTRIBUTE_USER_ID = "authUserId";
    public static final String ATTRIBUTE_USERNAME = "authUsername";
    public static final String ATTRIBUTE_SESSION_ID = "authSessionId";

    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/api/health",
            "/api/auth/register",
            "/api/auth/login");

    private static final String PUBLIC_FILE_UPLOAD_METHOD = "POST";
    private static final String PUBLIC_FILE_UPLOAD_PATH = "/api/files";

    private final AuthService authService;

    public AuthFilter(AuthService authService) {
        this.authService = authService;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse res = (HttpServletResponse) response;

        if ("OPTIONS".equalsIgnoreCase(req.getMethod()) || isPublic(req)) {
            chain.doFilter(request, response);
            return;
        }

        String token = HttpUtil.extractBearerToken(req);
        if (token == null) {
            logger.info("Unauthorized request without bearer token: {} {}",
                    req.getMethod(), req.getRequestURI());
            GlobalExceptionHandler.write(res,
                    new UnauthorizedException("Authentication required"));
            return;
        }

        AuthenticatedUser user;
        try {
            user = authService.authenticate(token);
        } catch (RuntimeException e) {
            logger.info("Rejected bearer authentication for {} {}",
                    req.getMethod(), req.getRequestURI());
            GlobalExceptionHandler.write(res, e);
            return;
        }

        req.setAttribute(ATTRIBUTE_USER_ID, user.getUserId());
        req.setAttribute(ATTRIBUTE_USERNAME, user.getUsername());
        req.setAttribute(ATTRIBUTE_SESSION_ID, user.getSessionId());
        chain.doFilter(request, response);
    }

    private static boolean isPublic(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        return PUBLIC_PATHS.contains(path) || isPublicFileUpload(request.getMethod(), path);
    }

    private static boolean isPublicFileUpload(String method, String path) {
        return PUBLIC_FILE_UPLOAD_METHOD.equalsIgnoreCase(method)
                && PUBLIC_FILE_UPLOAD_PATH.equals(path);
    }
}
