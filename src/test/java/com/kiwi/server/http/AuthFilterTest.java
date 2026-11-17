package com.kiwi.server.http;

import com.kiwi.server.service.auth.AuthService;
import com.kiwi.server.service.auth.AuthenticatedUser;
import com.kiwi.server.service.auth.LoginResult;
import com.kiwi.server.service.auth.UserAccount;
import com.kiwi.server.exception.UnauthorizedException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthFilterTest {
    private static final String TOKEN = "good-token";
    private static final UUID SESSION_ID = UUID.randomUUID();

    @Test
    void rejectsMissingAndMalformedBearerHeaders() throws Exception {
        for (String header : new String[]{null, "Token abc", "Bearer", "Bearer "}) {
            StubAuthService service = new StubAuthService();
            ResponseCapture capture = new ResponseCapture();
            AtomicBoolean continued = new AtomicBoolean(false);

            new AuthFilter(service).doFilter(
                    request("GET", "/api/auth/me", header, new HashMap<>()),
                    response(capture),
                    chain(continued));

            assertEquals(401, capture.status);
            assertEquals("Bearer", capture.headers.get("WWW-Authenticate"));
            assertFalse(continued.get());
            assertEquals(0, service.authenticateCalls.get());
            assertFalse(capture.body.toString().contains(TOKEN));
        }
    }

    @Test
    void rejectsInvalidToken() throws Exception {
        StubAuthService service = new StubAuthService();
        ResponseCapture capture = new ResponseCapture();
        AtomicBoolean continued = new AtomicBoolean(false);

        new AuthFilter(service).doFilter(
                request("GET", "/api/auth/me", "Bearer bad-token", new HashMap<>()),
                response(capture),
                chain(continued));

        assertEquals(401, capture.status);
        assertEquals(1, service.authenticateCalls.get());
        assertFalse(continued.get());
    }

    @Test
    void acceptsValidTokenAndSetsRequestAttributes() throws Exception {
        StubAuthService service = new StubAuthService();
        ResponseCapture capture = new ResponseCapture();
        AtomicBoolean continued = new AtomicBoolean(false);
        Map<String, Object> attributes = new HashMap<>();

        new AuthFilter(service).doFilter(
                request("GET", "/api/auth/me", "Bearer " + TOKEN, attributes),
                response(capture),
                chain(continued));

        assertTrue(continued.get());
        assertEquals(1, service.authenticateCalls.get());
        assertEquals(7L, attributes.get(AuthFilter.ATTRIBUTE_USER_ID));
        assertEquals("alice", attributes.get(AuthFilter.ATTRIBUTE_USERNAME));
        assertEquals(SESSION_ID, attributes.get(AuthFilter.ATTRIBUTE_SESSION_ID));
        assertEquals(200, capture.status);
    }

    @Test
    void publicPathsAndOptionsSkipAuthentication() throws Exception {
        for (String path : new String[]{
                "/api/health", "/api/auth/register", "/api/auth/login"}) {
            assertSkips(path, "GET");
        }
        assertSkips("/api/files", "POST");
        assertSkips("/api/keys/1", "OPTIONS");
    }

    @Test
    void onlyExactFileUploadRouteBypassesBearerAuthentication() throws Exception {
        for (String path : new String[]{
                "/api/files/token", "/api/files/1", "/api/files", "/api/files/"}) {
            assertRejectsWith401(path, "GET");
        }
        assertRejectsWith401("/api/files", "PUT");
        assertRejectsWith401("/api/files/", "POST");
        assertRejectsWith401("/api/files/token", "POST");
    }

    private static void assertRejectsWith401(String path, String method) throws Exception {
        StubAuthService service = new StubAuthService();
        ResponseCapture capture = new ResponseCapture();
        AtomicBoolean continued = new AtomicBoolean(false);

        new AuthFilter(service).doFilter(
                request(method, path, null, new HashMap<>()),
                response(capture),
                chain(continued));

        assertEquals(401, capture.status);
        assertFalse(continued.get());
        assertEquals(0, service.authenticateCalls.get());
    }

    private static void assertSkips(String path, String method) throws Exception {
        StubAuthService service = new StubAuthService();
        AtomicBoolean continued = new AtomicBoolean(false);

        new AuthFilter(service).doFilter(
                request(method, path, null, new HashMap<>()),
                response(new ResponseCapture()),
                chain(continued));

        assertTrue(continued.get());
        assertEquals(0, service.authenticateCalls.get());
    }

    private static FilterChain chain(AtomicBoolean continued) {
        return (request, response) -> continued.set(true);
    }

    private static HttpServletRequest request(String httpMethod, String path,
                                              String authorization,
                                              Map<String, Object> attributes) {
        return (HttpServletRequest) Proxy.newProxyInstance(
                AuthFilterTest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMethod" -> httpMethod;
                    case "getRequestURI" -> path;
                    case "getContextPath" -> "";
                    case "getHeader" -> "Authorization".equalsIgnoreCase((String) args[0])
                            ? authorization : null;
                    case "setAttribute" -> {
                        attributes.put((String) args[0], args[1]);
                        yield null;
                    }
                    case "getAttribute" -> attributes.get((String) args[0]);
                    case "toString" -> "HttpServletRequest";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static HttpServletResponse response(ResponseCapture capture) {
        return (HttpServletResponse) Proxy.newProxyInstance(
                AuthFilterTest.class.getClassLoader(),
                new Class<?>[]{HttpServletResponse.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getWriter" -> new PrintWriter(capture.body);
                    case "setStatus" -> {
                        capture.status = (int) args[0];
                        yield null;
                    }
                    case "setContentType" -> {
                        capture.contentType = (String) args[0];
                        yield null;
                    }
                    case "setCharacterEncoding" -> {
                        capture.charset = (String) args[0];
                        yield null;
                    }
                    case "setHeader" -> {
                        capture.headers.put((String) args[0], (String) args[1]);
                        yield null;
                    }
                    case "isCommitted" -> false;
                    case "toString" -> "HttpServletResponse";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static final class ResponseCapture {
        private int status = 200;
        private final Map<String, String> headers = new HashMap<>();
        private final StringWriter body = new StringWriter();
        private String contentType;
        private String charset;
    }

    private static final class StubAuthService implements AuthService {
        private final AtomicInteger authenticateCalls = new AtomicInteger();

        @Override
        public LoginResult register(String username, String password,
                                    String encryptionPublicKey,
                                    String identitySigningPublicKey) {
            throw new UnsupportedOperationException("Not used in filter tests");
        }

        @Override
        public LoginResult login(String username, String password) {
            throw new UnsupportedOperationException("Not used in filter tests");
        }

        @Override
        public AuthenticatedUser authenticate(String token) {
            authenticateCalls.incrementAndGet();
            if (TOKEN.equals(token)) {
                return new AuthenticatedUser(7L, "alice", SESSION_ID);
            }
            throw new UnauthorizedException("Authentication required");
        }

        @Override
        public UserAccount getAccount(long userId) {
            throw new UnsupportedOperationException("Not used in filter tests");
        }

        @Override
        public void logout(long userId, UUID sessionId) {
            throw new UnsupportedOperationException("Not used in filter tests");
        }
    }
}
