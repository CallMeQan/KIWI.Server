package com.kiwi.server.exception;

import com.google.gson.JsonParseException;
import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.util.JsonUtil;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Converts expected and unexpected failures into the uniform API envelope.
 * Stack traces stay in the server log; clients receive a generic 500 message.
 */
public final class GlobalExceptionHandler {
    private static final Logger logger = Logger.getLogger(GlobalExceptionHandler.class.getName());

    private GlobalExceptionHandler() {
    }

    public static void write(HttpServletResponse response, Throwable error) throws IOException {
        if (response.isCommitted()) {
            logger.log(Level.WARNING, "Response already committed while handling "
                    + error.getClass().getSimpleName());
            return;
        }

        if (error instanceof MethodNotAllowedException methodError) {
            response.setHeader("Allow", methodError.getAllowedMethod());
        }
        if (error instanceof UnauthorizedException) {
            response.setHeader("WWW-Authenticate", "Bearer");
        }

        int status = 500;
        String message = "Internal server error";

        if (error instanceof ApiException apiError) {
            status = apiError.getHttpStatus();
            message = apiError.getMessage();
            logger.fine("API failure status=" + status
                    + " errorCode=" + apiError.getErrorCode());
        } else if (error instanceof JsonParseException) {
            status = 400;
            message = "Malformed JSON body";
        } else {
            logger.log(Level.SEVERE, "Unhandled request failure", error);
        }

        response.setStatus(status);
        response.setContentType("application/json;charset=utf-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(JsonUtil.GSON.toJson(ApiResponse.error(message)));
    }
}
