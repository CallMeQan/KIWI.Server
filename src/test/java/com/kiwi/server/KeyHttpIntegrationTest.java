package com.kiwi.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.util.JsonUtil;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class KeyHttpIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";
    private static final String PASSWORD = "correct horse battery staple";

    private Database database;
    private Main app;
    private HttpClient client;
    private String baseUrl;
    private Path uploadDir;
    private final List<String> usernames = new ArrayList<>();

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

        uploadDir = Files.createTempDirectory("kiwi-key-http-");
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
        if (database != null && !usernames.isEmpty()) {
            for (String username : usernames) {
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
    void putAndFetchCanonicalAndAliasRoutes() throws Exception {
        long userId = register();
        String token = login();

        String identity = "  identity-key+/=  ";
        String signed = "signed-pre-key\nsecond-line";
        String signature = "signature-value";

        HttpResponse<String> put = putBundle(token, identity, signed, signature);
        assertEquals(200, put.statusCode());
        JsonObject putData = json(put).getAsJsonObject("data");
        assertEquals(userId, putData.get("userId").getAsLong());
        assertEquals(identity, putData.get("identityKey").getAsString());
        assertEquals(signed, putData.get("signedPreKey").getAsString());
        assertEquals(signature, putData.get("preKeySignature").getAsString());
        Instant firstUpdatedAt = Instant.parse(putData.get("updatedAt").getAsString());
        assertNotNull(firstUpdatedAt);

        HttpResponse<String> canonical = get("/api/keys/bundle/" + userId, token);
        assertEquals(200, canonical.statusCode());
        assertBundle(json(canonical).getAsJsonObject("data"), userId,
                identity, signed, signature, firstUpdatedAt);

        HttpResponse<String> alias = get("/api/keys/" + userId, token);
        assertEquals(200, alias.statusCode());
        assertBundle(json(alias).getAsJsonObject("data"), userId,
                identity, signed, signature, firstUpdatedAt);

        Thread.sleep(10L);
        HttpResponse<String> replaced = putBundle(token, "identity-2",
                "signed-2", "signature-2");
        assertEquals(200, replaced.statusCode());
        JsonObject replacedData = json(replaced).getAsJsonObject("data");
        Instant secondUpdatedAt = Instant.parse(
                replacedData.get("updatedAt").getAsString());
        assertTrue(secondUpdatedAt.isAfter(firstUpdatedAt));

        JsonObject fetchedReplacement = json(get("/api/keys/" + userId, token))
                .getAsJsonObject("data");
        assertEquals("identity-2", fetchedReplacement.get("identityKey").getAsString());
        assertEquals("signed-2", fetchedReplacement.get("signedPreKey").getAsString());
        assertEquals("signature-2",
                fetchedReplacement.get("preKeySignature").getAsString());
    }

    @Test
    void anyAuthenticatedUserCanFetchAnotherUsersBundle() throws Exception {
        long ownerId = register();
        String ownerToken = login();
        putBundle(ownerToken, "owner-identity", "owner-signed", "owner-signature");

        String otherUsername = uniqueUsername();
        register(otherUsername);
        String otherToken = login(otherUsername);

        HttpResponse<String> response = get("/api/keys/bundle/" + ownerId, otherToken);
        assertEquals(200, response.statusCode());
        JsonObject data = json(response).getAsJsonObject("data");
        assertEquals(ownerId, data.get("userId").getAsLong());
        assertEquals("owner-identity", data.get("identityKey").getAsString());
        assertEquals("owner-signed", data.get("signedPreKey").getAsString());
        assertEquals("owner-signature", data.get("preKeySignature").getAsString());
    }

    @Test
    void missingBundleAndSoftDeletedUserReturnNotFound() throws Exception {
        long ownerId = register();
        String ownerToken = login();
        putBundle(ownerToken, "identity", "signed", "signature");

        assertEquals(404, get("/api/keys/bundle/" + (ownerId + 1_000_000L),
                ownerToken).statusCode());

        String targetUsername = uniqueUsername();
        long targetId = register(targetUsername);
        String targetToken = login(targetUsername);
        putBundle(targetToken, "target-identity", "target-signed", "target-signature");

        database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE users SET deleted_at = now() WHERE id = ?")) {
                statement.setLong(1, targetId);
                statement.executeUpdate();
            }
            return null;
        });

        assertEquals(404, get("/api/keys/bundle/" + targetId, ownerToken).statusCode());
        assertEquals(404, get("/api/keys/" + targetId, ownerToken).statusCode());
    }

    @Test
    void rejectsInvalidRequestsWithTheStandardEnvelope() throws Exception {
        long userId = register();
        String token = login();

        HttpResponse<String> missingToken = get("/api/keys/bundle/" + userId, null);
        assertEquals(401, missingToken.statusCode());
        assertEquals("Bearer",
                missingToken.headers().firstValue("WWW-Authenticate").orElse(null));

        HttpResponse<String> missingBody = putRaw(token, "");
        assertEquals(400, missingBody.statusCode());
        assertFalse(json(missingBody).get("success").getAsBoolean());

        HttpResponse<String> blankField = putBundle(token, " ", "signed", "signature");
        assertEquals(400, blankField.statusCode());

        HttpResponse<String> malformedId = get("/api/keys/bundle/not-a-number", token);
        assertEquals(400, malformedId.statusCode());

        HttpResponse<String> wrongPutMethod = postRaw("/api/keys/bundle", token,
                JsonUtil.GSON.toJson(Map.of("identityKey", "a")));
        assertEquals(405, wrongPutMethod.statusCode());
        assertEquals("PUT",
                wrongPutMethod.headers().firstValue("Allow").orElse(null));

        HttpResponse<String> wrongGetMethod = postRaw("/api/keys/bundle/" + userId,
                token, "{}");
        assertEquals(405, wrongGetMethod.statusCode());
        assertEquals("GET", wrongGetMethod.headers().firstValue("Allow").orElse(null));
    }

    private long register() throws Exception {
        return register(uniqueUsername());
    }

    private long register(String username) throws Exception {
        usernames.add(username);
        HttpResponse<String> response = postJson("/api/auth/register", null,
                Map.of("username", username, "password", PASSWORD));
        assertEquals(201, response.statusCode());
        return userIdOf(username);
    }

    private long userIdOf(String username) throws Exception {
        HttpResponse<String> response = postJson("/api/auth/login", null,
                Map.of("username", username, "password", PASSWORD));
        assertEquals(200, response.statusCode());
        return json(response).getAsJsonObject("data").get("userId").getAsLong();
    }

    private String login() throws Exception {
        return login(usernames.get(0));
    }

    private String login(String username) throws Exception {
        HttpResponse<String> response = postJson("/api/auth/login", null,
                Map.of("username", username, "password", PASSWORD));
        assertEquals(200, response.statusCode());
        return json(response).getAsJsonObject("data").get("token").getAsString();
    }

    private HttpResponse<String> putBundle(String token, String identityKey,
                                           String signedPreKey, String preKeySignature)
            throws Exception {
        return putRaw(token, JsonUtil.GSON.toJson(Map.of(
                "identityKey", identityKey,
                "signedPreKey", signedPreKey,
                "preKeySignature", preKeySignature)));
    }

    private HttpResponse<String> putRaw(String token, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                        URI.create(baseUrl + "/api/keys/bundle"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJson(String path, String token, Object body)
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

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(5))
                .GET();
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void assertBundle(JsonObject data, long userId, String identity,
                                     String signed, String signature,
                                     Instant updatedAt) {
        assertEquals(userId, data.get("userId").getAsLong());
        assertEquals(identity, data.get("identityKey").getAsString());
        assertEquals(signed, data.get("signedPreKey").getAsString());
        assertEquals(signature, data.get("preKeySignature").getAsString());
        assertEquals(updatedAt, Instant.parse(data.get("updatedAt").getAsString()));
    }

    private static JsonObject json(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private static String uniqueUsername() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        return "kh_" + suffix;
    }
}
