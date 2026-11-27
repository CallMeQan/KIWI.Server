package com.kiwi.server.util;

import jakarta.servlet.http.HttpServletRequest;

public final class HttpUtil {
    private static final String BEARER = "Bearer";
    private static final String DELIVERY = "Delivery";

    private HttpUtil() {
    }

    public static String extractBearerToken(HttpServletRequest request) {
        return extractToken(request, BEARER, "bearer");
    }

    public static String extractDeliveryToken(HttpServletRequest request) {
        return extractToken(request, DELIVERY, "delivery");
    }

    private static String extractToken(HttpServletRequest request, String scheme, String label) {
        String header = request.getHeader("Authorization");
        if (header == null) {
            return null;
        }

        String value = header.trim();
        if (value.length() <= scheme.length()
                || !value.regionMatches(true, 0, scheme, 0, scheme.length())) {
            return null;
        }

        String rest = value.substring(scheme.length());
        if (rest.isEmpty() || !Character.isWhitespace(rest.charAt(0))) {
            return null;
        }

        String token = rest.trim();
        if (token.isEmpty()) {
            return null;
        }
        return token;
    }
}
