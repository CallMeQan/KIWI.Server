package com.callmeqan.http;

import com.callmeqan.utils.Json;
import com.callmeqan.utils.exceptions.ApiException;
import com.callmeqan.utils.exceptions.UnauthorizedException;
import com.callmeqan.utils.exceptions.ValidationException;
import com.google.gson.JsonParseException;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

import java.nio.charset.StandardCharsets;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Base handler for JSON API routes. Converts exceptions into consistent JSON errors.
 */
public abstract class ApiHandler extends Handler.Abstract {
    private static final Logger logger = Logger.getLogger(ApiHandler.class.getName());

    @Override
    public final boolean handle(Request request, Response response, Callback callback) {
        try {
            return handleApi(request, response, callback);
        } catch (ApiException e) {
            if (e instanceof UnauthorizedException) {
                response.getHeaders().put(HttpHeader.WWW_AUTHENTICATE, "Bearer");
            }
            JsonResponse.error(request, response, e.httpStatus(), e.errorCode(), e.getMessage(), callback);
            return true;
        } catch (JsonParseException e) {
            JsonResponse.error(request, response, 400, "VALIDATION_ERROR",
                    "Malformed JSON body", callback);
            return true;
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Unhandled API error for " + request.getHttpURI().getPath(), e);
            JsonResponse.error(request, response, 500, "INTERNAL_ERROR",
                    "Internal server error", callback);
            return true;
        }
    }

    protected abstract boolean handleApi(Request request, Response response, Callback callback)
            throws Exception;

    protected static boolean requireMethod(Request request, Response response, Callback callback,
                                           String method) {
        if (method.equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        request.consumeAvailable();
        response.getHeaders().put(HttpHeader.ALLOW, method);
        JsonResponse.error(request, response, 405, "METHOD_NOT_ALLOWED",
                "Method not allowed; use " + method, callback);
        return false;
    }

    protected static <T> T readJson(Request request, Class<T> type) throws Exception {
        String body = Content.Source.asString(request, StandardCharsets.UTF_8);
        if (body == null || body.isBlank()) {
            throw new ValidationException("Request body is required");
        }

        try {
            T value = Json.GSON.fromJson(body, type);
            if (value == null) {
                throw new ValidationException("Request body is required");
            }
            return value;
        } catch (JsonParseException e) {
            throw new ValidationException("Malformed JSON body");
        }
    }
}
