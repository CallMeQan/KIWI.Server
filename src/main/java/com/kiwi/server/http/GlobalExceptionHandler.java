package com.kiwi.server.http;

import com.kiwi.server.exception.ApiException;
import com.kiwi.server.exception.MethodNotAllowedException;
import com.kiwi.server.exception.UnauthorizedException;
import com.google.gson.JsonParseException;
import com.kiwi.server.dto.response.ApiResponse;
import com.kiwi.server.util.JsonUtil;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Converts expected and unexpected failures into the uniform API envelope.
 * Stack traces stay in the server log; clients receive a generic 500 message.
 */
public final class GlobalExceptionHandler {
    private static final Logger logger = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private GlobalExceptionHandler() {
    }

    public static void write(HttpServletResponse response, Throwable error) throws IOException {
        if (response.isCommitted()) {
            logger.warn("Response already committed while handling {}",
                    error.getClass().getSimpleName());
            return;
        }

        if (error instanceof MethodNotAllowedException) {
            MethodNotAllowedException methodError = (MethodNotAllowedException) error;
            response.setHeader("Allow", methodError.getAllowedMethod());
        }
        if (error instanceof UnauthorizedException) {
            response.setHeader("WWW-Authenticate", "Bearer");
        }

        int status = 500;
        String message = "Internal server error";

        if (error instanceof ApiException) {
            ApiException apiError = (ApiException) error;
            status = apiError.getHttpStatus();
            message = apiError.getMessage();
        } else if (error instanceof JsonParseException) {
            status = 400;
            message = "Malformed JSON body";
        } else {
            logger.error("Unhandled request failure", error);
        }

        response.setStatus(status);
        response.setContentType("application/json;charset=utf-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(JsonUtil.GSON.toJson(ApiResponse.error(message)));
    }
}
