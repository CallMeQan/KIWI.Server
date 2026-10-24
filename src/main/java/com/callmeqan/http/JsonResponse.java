package com.callmeqan.http;

import com.callmeqan.model.ErrorResponse;
import com.callmeqan.utils.Json;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

public final class JsonResponse {
    public static final String CONTENT_TYPE = "application/json;charset=utf-8";

    private JsonResponse() {
    }

    public static void send(Response response, int status, Object body, Callback callback) {
        String json = Json.GSON.toJson(body);
        byte[] payload = json.getBytes(StandardCharsets.UTF_8);

        response.setStatus(status);
        response.getHeaders().put(HttpHeader.CONTENT_TYPE, CONTENT_TYPE);
        response.getHeaders().put(HttpHeader.CONTENT_LENGTH, Integer.toString(payload.length));
        response.write(true, ByteBuffer.wrap(payload), callback);
    }

    public static void error(Request request, Response response, int status,
                             String code, String message, Callback callback) {
        String path = request.getHttpURI().getPath();
        send(response, status,
                new ErrorResponse(status, code, message, path, Instant.now()),
                callback);
    }
}
