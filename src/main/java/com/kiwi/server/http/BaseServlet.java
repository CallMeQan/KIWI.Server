package com.kiwi.server.http;

import com.google.gson.JsonParseException;
import com.kiwi.server.auth.AuthFilter;
import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.exception.GlobalExceptionHandler;
import com.kiwi.server.exception.MethodNotAllowedException;
import com.kiwi.server.exception.PayloadTooLargeException;
import com.kiwi.server.exception.UnauthorizedException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.util.JsonUtil;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.logging.Logger;

/**
 * Base controller for all API servlets.
 *
 * Subclasses implement {@link #handleRequest(HttpServletRequest, HttpServletResponse)}
 * and are free to use ordinary servlet calls. This class guarantees that every
 * failure becomes the same JSON envelope instead of Jetty's HTML error page.
 */
public abstract class BaseServlet extends HttpServlet {
    private static final Logger logger = Logger.getLogger(BaseServlet.class.getName());

    protected static final int MAX_JSON_BYTES = 1_048_576;

    @Override
    protected final void service(HttpServletRequest req, HttpServletResponse res)
            throws IOException {
        String method = req.getMethod();
        String uri = req.getRequestURI();
        logger.fine(() -> "Handling " + method + " " + uri);
        try {
            handleRequest(req, res);
            logger.fine(() -> "Completed " + method + " " + uri
                    + " status=" + res.getStatus());
        } catch (JsonParseException e) {
            logger.info(() -> "Malformed JSON for " + method + " " + uri);
            GlobalExceptionHandler.write(res, new ValidationException("Malformed JSON body", e));
        } catch (Exception e) {
            logger.fine(() -> "Request failed " + method + " " + uri
                    + ": " + e.getClass().getSimpleName());
            GlobalExceptionHandler.write(res, e);
        }
    }

    protected abstract void handleRequest(HttpServletRequest req, HttpServletResponse res) throws Exception;

    protected static void writeJson(HttpServletResponse res, int status, ApiResponse<?> body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=utf-8");
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        res.getWriter().write(JsonUtil.GSON.toJson(body));
    }

    protected static <T> T readJson(HttpServletRequest req, Class<T> type) throws IOException {
        long declaredLength = req.getContentLengthLong();
        if (declaredLength > MAX_JSON_BYTES) {
            throw new PayloadTooLargeException("JSON req body is too large");
        }

        byte[] bytes = req.getInputStream().readNBytes(MAX_JSON_BYTES + 1);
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

    protected static void requireMethod(HttpServletRequest req, String method) {
        if (!method.equalsIgnoreCase(req.getMethod())) {
            throw new MethodNotAllowedException(method);
        }
    }

    /**
     * Returns the authenticated user ID set by {@link AuthFilter}.
     */
    protected static long requireUserId(HttpServletRequest req) {
        Object value = req.getAttribute(AuthFilter.ATTRIBUTE_USER_ID);
        if (value instanceof Number number) {
            return number.longValue();
        }
        throw new UnauthorizedException("Authentication required");
    }
}
