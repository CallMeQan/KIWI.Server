package com.callmeqan.http;

import com.callmeqan.model.HealthResponse;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

import java.time.Instant;

public class HealthHandler extends ApiHandler {
    private static final String VERSION = "1.0-SNAPSHOT";

    @Override
    protected boolean handleApi(Request request, Response response, Callback callback) {
        if (!requireMethod(request, response, callback, "GET")) {
            return true;
        }

        JsonResponse.send(response, 200,
                new HealthResponse("ok", "kiwi-server", VERSION, Instant.now()),
                callback);
        return true;
    }
}
