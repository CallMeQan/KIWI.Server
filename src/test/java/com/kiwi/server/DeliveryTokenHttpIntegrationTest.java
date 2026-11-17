package com.kiwi.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.service.delivery.TokenHasher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class DeliveryTokenHttpIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";
    private static final String PASSWORD = "correct horse battery staple";

    private Database database;
    private Main app;
    private HttpClient client;
    private String baseUrl;
    private Path uploadDir;
    private String username;
    private String tokenHash;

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

        uploadDir = Files.createTempDirectory("kiwi-token-http-");
        AppConfig config = AppConfig.of(0, url, user, password, JWT_SECRET,
                uploadDir, 1440);
        database = new Database(config);
        app = new Main(config);
        app.start();
        baseUrl = "http://127.0.0.1:" + app.getPort();
        client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    @AfterEach
    void tearDown() throws IOException {
        if (app != null) {
            try {
                app.stop();
            } catch (Exception ignored) {
                // The assertions already report the actual failure.
            }
        }
        if (database != null) {
            if (tokenHash != null) {
                database.withConnection(connection -> {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "DELETE FROM delivery_tokens WHERE token_hash = ?")) {
                        statement.setString(1, tokenHash);
                        statement.executeUpdate();
                    }
                    return null;
                });
            }
            if (username != null) {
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
        if (uploadDir != null && Files.exists(uploadDir)) {
            try (var paths = Files.walk(uploadDir)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                        // Best-effort test cleanup.
                    }
                });
            }
        }
    }

    @Test
    void mintingRequiresJwtAndStoresOnlyTheHash() throws Exception {
        HttpResponse<String> unauthenticated = post("/api/files/token", null);
        assertEquals(401, unauthenticated.statusCode());
        assertEquals("Bearer",
                unauthenticated.headers().firstValue("WWW-Authenticate").orElse(null));

        registerAndLogin();
        Instant before = Instant.now();
        HttpResponse<String> response = post("/api/files/token", bearer());
        assertEquals(201, response.statusCode());
        assertEquals("no-store",
                response.headers().firstValue("Cache-Control").orElse(null));

        JsonObject data = json(response).getAsJsonObject("data");
        String rawToken = data.get("token").getAsString();
        assertEquals(43, rawToken.length());
        assertTrue(rawToken.matches("^[A-Za-z0-9_-]{43}$"));
        assertEquals("Delivery", data.get("tokenType").getAsString());

        Instant expiresAt = Instant.parse(data.get("expiresAt").getAsString());
        assertTrue(expiresAt.isAfter(before.plus(Duration.ofMinutes(9))));
        assertTrue(expiresAt.isBefore(before.plus(Duration.ofMinutes(11))));

        tokenHash = TokenHasher.hash(rawToken);
        assertTrue(tokenHash.matches("^[0-9a-f]{64}$"));
        assertNull(usedAt(tokenHash));
        assertNotNull(storedExpiresAt(tokenHash));
        assertEquals(0, countByRawToken(rawToken));
    }

    @Test
    void wrongMethodReturns405WithAllow() throws Exception {
        registerAndLogin();
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(baseUrl + "/api/files/token"))
                .timeout(Duration.ofSeconds(5))
                .header("Authorization", bearer())
                .GET()
                .build();

        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString());

        assertEquals(405, response.statusCode());
        assertEquals("POST", response.headers().firstValue("Allow").orElse(null));
    }

    private void registerAndLogin() throws Exception {
        username = "dt_" + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 24);
        HttpResponse<String> register = postJson("/api/auth/register",
                Map.of("username", username, "password", PASSWORD,
                        "encryptionPublicKey", "encryption-" + username,
                        "identitySigningPublicKey", "signing-" + username));
        assertEquals(201, register.statusCode());
        HttpResponse<String> login = postJson("/api/auth/login",
                Map.of("username", username, "password", PASSWORD,
                        "encryptionPublicKey", "encryption-" + username,
                        "identitySigningPublicKey", "signing-" + username));
        assertEquals(200, login.statusCode());
    }

    private String bearer() throws Exception {
        HttpResponse<String> login = postJson("/api/auth/login",
                Map.of("username", username, "password", PASSWORD,
                        "encryptionPublicKey", "encryption-" + username,
                        "identitySigningPublicKey", "signing-" + username));
        return "Bearer " + json(login).getAsJsonObject("data")
                .get("token").getAsString();
    }

    private HttpResponse<String> post(String path, String authorization)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.noBody());
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJson(String path, Object body) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(baseUrl + path))
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                com.kiwi.server.util.JsonUtil.GSON.toJson(body)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private Instant usedAt(String hash) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT used_at FROM delivery_tokens WHERE token_hash = ?")) {
                statement.setString(1, hash);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return com.kiwi.server.util.JdbcUtil.toInstant(
                            resultSet.getObject("used_at",
                                    java.time.OffsetDateTime.class));
                }
            }
        });
    }

    private Instant storedExpiresAt(String hash) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT expires_at FROM delivery_tokens WHERE token_hash = ?")) {
                statement.setString(1, hash);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return com.kiwi.server.util.JdbcUtil.toInstant(
                            resultSet.getObject("expires_at",
                                    java.time.OffsetDateTime.class));
                }
            }
        });
    }

    private long countByRawToken(String rawToken) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM delivery_tokens WHERE token_hash = ?")) {
                statement.setString(1, rawToken);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getLong(1);
                }
            }
        });
    }

    private static JsonObject json(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }
}
