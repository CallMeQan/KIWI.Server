package com.callmeqan.http;

import com.callmeqan.model.AuthResponse;
import com.callmeqan.model.LoginRequest;
import com.callmeqan.model.RegisterRequest;
import com.callmeqan.model.UserProfile;
import com.callmeqan.service.AuthService;
import com.callmeqan.utils.exceptions.UnauthorizedException;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

public class AuthHandler extends ApiHandler {
    private final AuthService authService;

    public AuthHandler(AuthService authService) {
        this.authService = authService;
    }

    @Override
    protected boolean handleApi(Request request, Response response, Callback callback) throws Exception {
        String path = Request.getPathInContext(request);
        switch (path) {
            case "/api/auth/register" -> {
                return register(request, response, callback);
            }
            case "/api/auth/login" -> {
                return login(request, response, callback);
            }
            case "/api/auth/me" -> {
                return me(request, response, callback);
            }
            default -> {
                JsonResponse.error(request, response, 404, "NOT_FOUND",
                        "Auth route not found", callback);
                return true;
            }
        }
    }

    private boolean register(Request request, Response response, Callback callback) throws Exception {
        if (!requireMethod(request, response, callback, "POST")) {
            return true;
        }

        RegisterRequest body = readJson(request, RegisterRequest.class);
        AuthResponse result = authService.register(body);
        JsonResponse.send(response, 201, result, callback);
        return true;
    }

    private boolean login(Request request, Response response, Callback callback) throws Exception {
        if (!requireMethod(request, response, callback, "POST")) {
            return true;
        }

        LoginRequest body = readJson(request, LoginRequest.class);
        AuthResponse result = authService.login(body);
        JsonResponse.send(response, 200, result, callback);
        return true;
    }

    private boolean me(Request request, Response response, Callback callback) {
        if (!requireMethod(request, response, callback, "GET")) {
            return true;
        }

        UserProfile profile = authService.authenticate(bearerToken(request));
        JsonResponse.send(response, 200, profile, callback);
        return true;
    }

    private static String bearerToken(Request request) {
        String header = request.getHeaders().get(HttpHeader.AUTHORIZATION);
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new UnauthorizedException("Missing bearer token");
        }

        String token = header.substring(7).trim();
        if (token.isEmpty()) {
            throw new UnauthorizedException("Missing bearer token");
        }
        return token;
    }
}
