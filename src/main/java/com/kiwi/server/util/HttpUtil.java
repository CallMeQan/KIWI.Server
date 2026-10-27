package com.kiwi.server.util;

import jakarta.servlet.http.HttpServletRequest;

import java.util.logging.Logger;

/**
 * HTTP header helpers shared by the auth filter and servlets.
 */
public final class HttpUtil {
    private static final Logger logger = Logger.getLogger(HttpUtil.class.getName());
    private static final String BEARER = "Bearer";

    private HttpUtil() {
    }

    /**
     * Returns the bearer token, or {@code null} when the header is missing,
     * malformed, or carries an empty token. The scheme is case-insensitive.
     */
    public static String extractBearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null) {
            logger.fine("Authorization header is absent");
            return null;
        }

        String value = header.trim();
        if (value.length() <= BEARER.length()
                || !value.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            logger.fine("Authorization header is not a bearer token");
            return null;
        }

        String rest = value.substring(BEARER.length());
        if (rest.isEmpty() || !Character.isWhitespace(rest.charAt(0))) {
            logger.fine("Authorization bearer value is malformed");
            return null;
        }

        String token = rest.trim();
        if (token.isEmpty()) {
            logger.fine("Authorization bearer value is empty");
            return null;
        }
        return token;
    }
}
