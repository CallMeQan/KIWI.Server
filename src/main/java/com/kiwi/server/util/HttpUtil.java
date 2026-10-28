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
    private static final String DELIVERY = "Delivery";

    private HttpUtil() {
    }

    /**
     * Returns the bearer token, or {@code null} when the header is missing,
     * malformed, or carries an empty token. The scheme is case-insensitive.
     */
    public static String extractBearerToken(HttpServletRequest request) {
        return extractToken(request, BEARER, "bearer");
    }

    /**
     * Returns the delivery token, or {@code null} when the header is missing,
     * malformed, or carries an empty token. The scheme is case-insensitive.
     */
    public static String extractDeliveryToken(HttpServletRequest request) {
        return extractToken(request, DELIVERY, "delivery");
    }

    private static String extractToken(HttpServletRequest request, String scheme, String label) {
        String header = request.getHeader("Authorization");
        if (header == null) {
            logger.debug("Authorization header is absent");
            return null;
        }

        String value = header.trim();
        if (value.length() <= scheme.length()
                || !value.regionMatches(true, 0, scheme, 0, scheme.length())) {
            logger.debug("Authorization header is not a {} token", label);
            return null;
        }

        String rest = value.substring(scheme.length());
        if (rest.isEmpty() || !Character.isWhitespace(rest.charAt(0))) {
            logger.debug("Authorization {} value is malformed", label);
            return null;
        }

        String token = rest.trim();
        if (token.isEmpty()) {
            logger.debug("Authorization {} value is empty", label);
            return null;
        }
        return token;
    }
}
