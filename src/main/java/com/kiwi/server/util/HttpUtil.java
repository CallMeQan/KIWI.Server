package com.kiwi.server.util;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * HTTP header helpers shared by the auth filter and servlets.
 */
public final class HttpUtil {
    private static final Logger logger = LoggerFactory.getLogger(HttpUtil.class);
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
            logger.debug("Authorization header is absent");
            return null;
        }

        String value = header.trim();
        if (value.length() <= BEARER.length()
                || !value.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            logger.debug("Authorization header is not a bearer token");
            return null;
        }

        String rest = value.substring(BEARER.length());
        if (rest.isEmpty() || !Character.isWhitespace(rest.charAt(0))) {
            logger.debug("Authorization bearer value is malformed");
            return null;
        }

        String token = rest.trim();
        if (token.isEmpty()) {
            logger.debug("Authorization bearer value is empty");
            return null;
        }
        return token;
    }
}
