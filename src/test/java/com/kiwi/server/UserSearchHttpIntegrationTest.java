package com.kiwi.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class UserSearchHttpIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";
    private static final String PASSWORD = "correct horse battery staple";

    private Database database;
    private Main app;
    private HttpClient client;
    private String baseUrl;
    private String searcherName;
    private String targetName;
    private String searcherToken;
    private long targetId;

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

        AppConfig config = AppConfig.of(0, url, user, password, JWT_SECRET,
                Path.of("."), 1440);
        database = new Database(config);
        app = new Main(config);
        app.start();
        baseUrl = "http://127.0.0.1:" + app.getPort();
        client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        searcherName = uniqueUsername("searcher");
        targetName = uniqueUsername("target");
        searcherToken = register(searcherName).get("token").getAsString();
        targetId = register(targetName).get("userId").getAsLong();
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
        if (database != null) {
            for (String name : List.of(searcherName, targetName)) {
                if (name == null) {
                    continue;
                }
                database.withConnection(connection -> {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "DELETE FROM users WHERE username = ?")) {
                        statement.setString(1, name);
                        statement.executeUpdate();
                    }
                    return null;
                });
            }
        }
    }

    @Test
    void searchReturnsOnlyUserIdAndUsername() throws Exception {
        HttpResponse<String> response = get(
                "/api/users/search?username=" + targetName, searcherToken);

        assertEquals(200, response.statusCode());
        JsonObject data = body(response).getAsJsonObject("data");
        assertEquals(targetId, data.get("userId").getAsLong());
        assertEquals(targetName, data.get("username").getAsString());
        assertEquals(2, data.keySet().size());
        assertFalse(data.has("displayName"));
    }

    @Test
    void searchRejectsUnknownBlankAndUnauthenticatedRequests() throws Exception {
        assertEquals(404, get("/api/users/search?username="
                + uniqueUsername("missing"), searcherToken).statusCode());
        assertEquals(400, get("/api/users/search?username=", searcherToken).statusCode());
        assertEquals(400, get("/api/users/search", searcherToken).statusCode());
        assertEquals(401, get("/api/users/search?username=" + targetName, null)
                .statusCode());
    }

    private JsonObject register(String username) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl
                        + "/api/auth/register"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtil.GSON.toJson(Map.of(
                        "username", username,
                        "password", PASSWORD,
                        "encryptionPublicKey", "encryption-" + username,
                        "identitySigningPublicKey", "signing-" + username))))
                .build();
        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, response.statusCode());
        return body(response).getAsJsonObject("data");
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

    private static JsonObject body(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private static String uniqueUsername(String prefix) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        return prefix + "_" + suffix;
    }
}
