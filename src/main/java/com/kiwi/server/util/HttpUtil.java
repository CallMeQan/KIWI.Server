package com.kiwi.server.util;

import jakarta.servlet.http.HttpServletRequest;

/**
 * HTTP header helpers shared by the auth filter and servlets.
 */
public final class HttpUtil {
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
            return null;
        }

        String value = header.trim();
        if (value.length() <= BEARER.length()
                || !value.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return null;
        }

        String rest = value.substring(BEARER.length());
        if (rest.isEmpty() || !Character.isWhitespace(rest.charAt(0))) {
            return null;
        }

        String token = rest.trim();
        return token.isEmpty() ? null : token;
    }
}
