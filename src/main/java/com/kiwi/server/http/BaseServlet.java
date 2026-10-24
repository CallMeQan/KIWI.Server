package com.kiwi.server.http;

import com.google.gson.JsonParseException;
import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.exception.GlobalExceptionHandler;
import com.kiwi.server.exception.MethodNotAllowedException;
import com.kiwi.server.exception.PayloadTooLargeException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.view.JsonUtil;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Base controller for all API servlets.
 *
 * Subclasses implement {@link #handleRequest(HttpServletRequest, HttpServletResponse)}
 * and are free to use ordinary servlet calls. This class guarantees that every
 * failure becomes the same JSON envelope instead of Jetty's HTML error page.
 */
public abstract class BaseServlet extends HttpServlet {
    protected static final int MAX_JSON_BYTES = 1_048_576;

    @Override
    protected final void service(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        try {
            handleRequest(request, response);
        } catch (JsonParseException e) {
            GlobalExceptionHandler.write(response,
                    new ValidationException("Malformed JSON body", e));
        } catch (Exception e) {
            GlobalExceptionHandler.write(response, e);
        }
    }

    protected abstract void handleRequest(HttpServletRequest request,
                                          HttpServletResponse response) throws Exception;

    protected static void writeJson(HttpServletResponse response, int status,
                                    ApiResponse<?> body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=utf-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(JsonUtil.GSON.toJson(body));
    }

    protected static <T> T readJson(HttpServletRequest request, Class<T> type)
            throws IOException {
        long declaredLength = request.getContentLengthLong();
        if (declaredLength > MAX_JSON_BYTES) {
            throw new PayloadTooLargeException("JSON request body is too large");
        }

        byte[] bytes = request.getInputStream().readNBytes(MAX_JSON_BYTES + 1);
        if (bytes.length > MAX_JSON_BYTES) {
            throw new PayloadTooLargeException("JSON request body is too large");
        }
        if (bytes.length == 0) {
            throw new ValidationException("Request body is required");
        }

        String json = new String(bytes, StandardCharsets.UTF_8);
        T value = JsonUtil.GSON.fromJson(json, type);
        if (value == null) {
            throw new ValidationException("Request body is required");
        }
        return value;
    }

    protected static void requireMethod(HttpServletRequest request, String method) {
        if (!method.equalsIgnoreCase(request.getMethod())) {
            throw new MethodNotAllowedException(method);
        }
    }
}
