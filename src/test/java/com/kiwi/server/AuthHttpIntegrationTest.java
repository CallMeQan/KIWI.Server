package com.kiwi.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.kiwi.server.auth.services.JwtTokenService;
import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.util.JsonUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AuthHttpIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";
    private static final String PASSWORD = "correct horse battery staple";

    private AppConfig config;
    private Database database;
    private Main app;
    private HttpClient client;
    private String baseUrl;
    private String username;

    @BeforeEach
    void setUp() throws Exception {
        String url = System.getenv("KIWI_TEST_DB_URL");
        String user = System.getenv("KIWI_TEST_DB_USER");
        String password = System.getenv("KIWI_TEST_DB_PASSWORD");

        assumeTrue(url != null && !url.isBlank()
                        && user != null && !user.isBlank()
                        && password != null && !password.isBlank(),
                "KIWI_TEST_DB_URL, KIWI_TEST_DB_USER, and "
                        + "KIWI_TEST_DB_PASSWORD are not set");

        config = AppConfig.of(0, url, user, password, JWT_SECRET, Path.of("."), 1440);
        database = new Database(config);
        app = new Main(config);
        app.start();
        baseUrl = "http://127.0.0.1:" + app.getPort();
        client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        username = uniqueUsername();
    }

    @AfterEach
    void tearDown() {
        if (app != null) {
            try {
                app.stop();
            } catch (Exception ignored) {
                // The assertions already report the actual failure.
            }
        }
        if (database != null && username != null) {
            database.withConnection(connection -> {
                try (PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM users WHERE username = ?")) {
                    statement.setString(1, username);
                    statement.executeUpdate();
                }
                return null;
            });
        }
    }

    @Test
    void registerLoginMeLogoutFlow() throws Exception {
        HttpResponse<String> register = post("/api/auth/register", null,
                registration(username, PASSWORD));
        assertEquals(201, register.statusCode());
        JsonObject registerBody = json(register);
        assertTrue(registerBody.get("success").getAsBoolean());
        JsonObject registered = registerBody.getAsJsonObject("data");
        long userId = registered.get("userId").getAsLong();
        assertEquals(username, registered.get("username").getAsString());
        assertFalse(registered.get("token").getAsString().isBlank());
        assertEquals("Bearer", registered.get("tokenType").getAsString());
        assertNotNull(registered.get("expiresAt").getAsString());
        assertFalse(register.body().contains("$2a$"));

        assertEquals(1, countUsers(userId));
        assertEquals(1, countProfiles(userId));
        assertEquals(1, countKeyBundles(userId));

        String registerToken = registered.get("token").getAsString();
        assertEquals(200, get("/api/auth/me", registerToken).statusCode());

        HttpResponse<String> duplicate = post("/api/auth/register", null,
                registration(username, PASSWORD));
        assertEquals(409, duplicate.statusCode());

        HttpResponse<String> wrongPassword = post("/api/auth/login", null,
                credentials(username, "wrong password"));
        HttpResponse<String> unknownUser = post("/api/auth/login", null,
                credentials(uniqueUsername(), PASSWORD));
        assertEquals(401, wrongPassword.statusCode());
        assertEquals(401, unknownUser.statusCode());
        assertEquals(json(wrongPassword).get("message").getAsString(),
                json(unknownUser).get("message").getAsString());

        HttpResponse<String> login = post("/api/auth/login", null,
                credentials(username, PASSWORD));
        assertEquals(200, login.statusCode());
        JsonObject loginData = json(login).getAsJsonObject("data");
        String token = loginData.get("token").getAsString();
        assertFalse(token.isBlank());
        assertEquals("Bearer", loginData.get("tokenType").getAsString());
        assertNotNull(loginData.get("expiresAt").getAsString());
        assertEquals(userId, loginData.get("userId").getAsLong());

        HttpResponse<String> me = get("/api/auth/me", token);
        assertEquals(200, me.statusCode());
        JsonObject meData = json(me).getAsJsonObject("data");
        assertEquals(userId, meData.get("userId").getAsLong());
        assertEquals(username, meData.get("username").getAsString());
        assertTrue(meData.get("displayName").isJsonNull());

        HttpResponse<String> logout = post("/api/auth/logout", token, null);
        assertEquals(200, logout.statusCode());
        assertTrue(json(logout).get("success").getAsBoolean());
        assertTrue(json(logout).get("data").isJsonNull());

        HttpResponse<String> afterLogout = get("/api/auth/me", token);
        assertEquals(401, afterLogout.statusCode());
        assertEquals("Bearer",
                afterLogout.headers().firstValue("WWW-Authenticate").orElse(null));

        HttpResponse<String> logoutAgain = post("/api/auth/logout", token, null);
        assertEquals(401, logoutAgain.statusCode());
    }

    @Test
    void secondLoginRevokesFirstToken() throws Exception {
        assertEquals(201, post("/api/auth/register", null,
                registration(username, PASSWORD)).statusCode());

        String firstToken = loginToken();
        String secondToken = loginToken();

        assertEquals(401, get("/api/auth/me", firstToken).statusCode());
        assertEquals(200, get("/api/auth/me", secondToken).statusCode());
    }

    @Test
    void filterRejectsMissingMalformedExpiredAndTamperedTokens() throws Exception {
        assertEquals(201, post("/api/auth/register", null,
                registration(username, PASSWORD)).statusCode());
        String token = loginToken();

        assertUnauthorized(get("/api/auth/me", null));
        assertUnauthorized(get("/api/auth/me", "not-a-jwt"));

        int signatureStart = token.lastIndexOf('.') + 1;
        char signatureChar = token.charAt(signatureStart);
        char replacement = signatureChar == 'A' ? 'B' : 'A';
        String tampered = token.substring(0, signatureStart) + replacement
                + token.substring(signatureStart + 1);
        assertUnauthorized(get("/api/auth/me", tampered));

        JwtTokenService tokenService = new JwtTokenService(JWT_SECRET, "kiwi-server");
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String expired = tokenService.issue(1L, username, UUID.randomUUID(),
                now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS));
        assertUnauthorized(get("/api/auth/me", expired));

        assertUnauthorized(get("/api/keys/1", null));
        assertUnauthorized(get("/api/does-not-exist", null));
        assertEquals(404, get("/api/does-not-exist", token).statusCode());
    }

    @Test
    void validationAndMethodErrorsUseTheEnvelope() throws Exception {
        HttpResponse<String> badJson = postRaw("/api/auth/register", null, "{not-json");
        assertEquals(400, badJson.statusCode());
        assertFalse(json(badJson).get("success").getAsBoolean());

        HttpResponse<String> shortPassword = post("/api/auth/register", null,
                registration(username, "short"));
        assertEquals(400, shortPassword.statusCode());

        HttpResponse<String> wrongMethod = get("/api/auth/register", null);
        assertEquals(405, wrongMethod.statusCode());
        assertEquals("POST", wrongMethod.headers().firstValue("Allow").orElse(null));

        assertEquals(201, post("/api/auth/register", null,
                registration(username, PASSWORD)).statusCode());
        String token = loginToken();

        HttpResponse<String> meWrongMethod = post("/api/auth/me", token, null);
        assertEquals(405, meWrongMethod.statusCode());
        assertEquals("GET", meWrongMethod.headers().firstValue("Allow").orElse(null));
        assertTrue(json(meWrongMethod).get("data").isJsonNull());
    }

    private String loginToken() throws Exception {
        HttpResponse<String> login = post("/api/auth/login", null,
                credentials(username, PASSWORD));
        assertEquals(200, login.statusCode());
        return json(login).getAsJsonObject("data").get("token").getAsString();
    }

    private long countUsers(long userId) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM users WHERE id = ?")) {
                statement.setLong(1, userId);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getLong(1);
                }
            }
        });
    }

    private long countProfiles(long userId) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM profiles WHERE user_id = ?")) {
                statement.setLong(1, userId);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getLong(1);
                }
            }
        });
    }

    private long countKeyBundles(long userId) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM key_bundles WHERE user_id = ?")) {
                statement.setLong(1, userId);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getLong(1);
                }
            }
        });
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(5))
                .GET();
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String token, Map<String, String> body)
            throws Exception {
        return postRaw(path, token, JsonUtil.GSON.toJson(body));
    }

    private HttpResponse<String> postRaw(String path, String token, String body)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void assertUnauthorized(HttpResponse<String> response) {
        assertEquals(401, response.statusCode());
        assertEquals("Bearer",
                response.headers().firstValue("WWW-Authenticate").orElse(null));
        assertFalse(json(response).get("success").getAsBoolean());
        assertTrue(json(response).get("data").isJsonNull());
    }

    private static JsonObject json(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private static Map<String, String> credentials(String username, String password) {
        return Map.of("username", username, "password", password);
    }

    private static Map<String, String> registration(String username, String password) {
        return Map.of(
                "username", username,
                "password", password,
                "encryptionPublicKey", "encryption-key-" + username,
                "identitySigningPublicKey", "signing-key-" + username);
    }

    private static String uniqueUsername() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        return "it_" + suffix;
    }
}
