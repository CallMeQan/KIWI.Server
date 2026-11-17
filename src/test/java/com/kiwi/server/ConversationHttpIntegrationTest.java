package com.kiwi.server;

import com.kiwi.server.util.JsonUtil;
import com.kiwi.server.model.MemberRole;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.ConversationDao;
import com.kiwi.server.dao.ConversationDaoImpl;
import com.kiwi.server.model.ConversationMember;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ConversationHttpIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";
    private static final String PASSWORD = "correct horse battery staple";

    private AppConfig config;
    private Database database;
    private ConversationDao conversationDao;
    private Main app;
    private HttpClient client;
    private String baseUrl;
    private String aliceName;
    private String bobName;
    private String charlieName;
    private long aliceId;
    private long bobId;
    private long charlieId;
    private String aliceToken;
    private String bobToken;
    private String charlieToken;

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
        conversationDao = new ConversationDaoImpl(database);
        app = new Main(config);
        app.start();
        baseUrl = "http://127.0.0.1:" + app.getPort();
        client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        aliceName = uniqueUsername("alice");
        bobName = uniqueUsername("bob");
        charlieName = uniqueUsername("charlie");
        aliceId = registerAndLogin(aliceName).userId;
        bobId = registerAndLogin(bobName).userId;
        charlieId = registerAndLogin(charlieName).userId;
        aliceToken = login(aliceName);
        bobToken = login(bobName);
        charlieToken = login(charlieName);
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
            for (long userId : List.of(aliceId, bobId, charlieId)) {
                if (userId <= 0) {
                    continue;
                }
                database.withConnection(connection -> {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "DELETE FROM conversations WHERE conversation_id IN "
                                    + "(SELECT conversation_id FROM conversation_members "
                                    + "WHERE user_id = ?)")) {
                        statement.setLong(1, userId);
                        statement.executeUpdate();
                    }
                    return null;
                });
            }
            for (String username : List.of(aliceName, bobName, charlieName)) {
                if (username == null) {
                    continue;
                }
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
    }

    @Test
    void directAndGroupRoutesUseTheEnvelopeAndEnforceMembership() throws Exception {
        HttpResponse<String> direct = post("/api/conversations/direct", aliceToken,
                "{\"peerId\":" + bobId + "}");
        assertEquals(200, direct.statusCode());
        JsonObject directData = data(direct);
        long directId = directData.get("conversationId").getAsLong();
        assertEquals("DIRECT", directData.get("type").getAsString());
        assertEquals(MemberRole.MEMBER.name(),
                directData.get("myRole").getAsString());
        assertEquals(2, directData.getAsJsonArray("memberIds").size());
        assertTrue(directData.get("encryptedMeta").isJsonNull());

        HttpResponse<String> directAgain = post("/api/conversations/direct", aliceToken,
                "{\"peerId\":" + bobId + "}");
        assertEquals(200, directAgain.statusCode());
        assertEquals(directId, data(directAgain).get("conversationId").getAsLong());

        HttpResponse<String> bobDirect = get("/api/conversations/" + directId, bobToken);
        assertEquals(200, bobDirect.statusCode());

        String meta = "  opaque-group-meta\nwith padding  ";
        HttpResponse<String> group = post("/api/conversations/group", aliceToken,
                JsonUtil.json("encryptedMeta", meta));
        assertEquals(201, group.statusCode());
        JsonObject groupData = data(group);
        long groupId = groupData.get("conversationId").getAsLong();
        assertEquals("GROUP", groupData.get("type").getAsString());
        assertEquals(MemberRole.OWNER.name(), groupData.get("myRole").getAsString());
        assertEquals(meta, groupData.get("encryptedMeta").getAsString());

        conversationDao.addMember(groupId, bobId,
                MemberRole.MEMBER, 0L);
        assertEquals(200, get("/api/conversations/" + groupId, bobToken).statusCode());
        assertEquals(403, put("/api/conversations/" + groupId + "/meta", bobToken,
                JsonUtil.json("encryptedMeta", "bob-meta")).statusCode());
        assertEquals(403, get("/api/conversations/" + groupId, charlieToken).statusCode());
        assertEquals(401, get("/api/conversations/" + groupId, null).statusCode());

        HttpResponse<String> list = get("/api/conversations", aliceToken);
        assertEquals(200, list.statusCode());
        JsonArray conversations = body(list).getAsJsonArray("data");
        assertTrue(conversations.size() >= 2);

        String updatedMeta = "  second-meta\n";
        HttpResponse<String> update = put("/api/conversations/" + groupId + "/meta",
                aliceToken, JsonUtil.json("encryptedMeta", updatedMeta));
        assertEquals(200, update.statusCode());
        assertEquals(updatedMeta, data(update).get("encryptedMeta").getAsString());

        assertEquals(400, get("/api/conversations/not-a-number", aliceToken).statusCode());
        assertEquals(404, get("/api/conversations/999999999", aliceToken).statusCode());
    }

    @Test
    void messagesUseOpaqueRelayAndPerMemberCursor() throws Exception {
        long conversationId = data(post("/api/conversations/direct", aliceToken,
                "{\"peerId\":" + bobId + "}")).get("conversationId").getAsLong();

        HttpResponse<String> first = post("/api/messages", aliceToken,
                messageJson(conversationId, "  cipher-1\n+/=  ", "iv-1+/=",
                        "TEXT", "msg-1"));
        assertEquals(201, first.statusCode());
        JsonObject firstData = data(first);
        long firstMessageId = firstData.get("messageId").getAsLong();
        assertFalse(firstData.get("duplicate").getAsBoolean());

        HttpResponse<String> duplicate = post("/api/messages", aliceToken,
                messageJson(conversationId, "different", "different-iv",
                        "TEXT", "msg-1"));
        assertEquals(201, duplicate.statusCode());
        assertTrue(data(duplicate).get("duplicate").getAsBoolean());
        assertEquals(firstMessageId, data(duplicate).get("messageId").getAsLong());

        assertEquals(201, post("/api/messages", bobToken,
                messageJson(conversationId, "cipher-2", "iv-2", "FILE_KEY",
                        "msg-2")).statusCode());

        HttpResponse<String> fetched = get("/api/messages/" + conversationId, bobToken);
        assertEquals(200, fetched.statusCode());
        JsonObject fetchedData = data(fetched);
        JsonArray messages = fetchedData.getAsJsonArray("messages");
        assertEquals(2, messages.size());
        assertEquals("  cipher-1\n+/=  ",
                messages.get(0).getAsJsonObject().get("ciphertext").getAsString());
        assertEquals("iv-1+/=",
                messages.get(0).getAsJsonObject().get("iv").getAsString());
        assertEquals(firstMessageId,
                messages.get(0).getAsJsonObject().get("messageId").getAsLong());

        HttpResponse<String> secondFetch = get("/api/messages/" + conversationId,
                bobToken);
        assertEquals(2, data(secondFetch).getAsJsonArray("messages").size(),
                "history reads are repeatable; the client owns the cursor");

        assertEquals(403, get("/api/messages/" + conversationId, charlieToken).statusCode());
        assertEquals(403, post("/api/messages", charlieToken,
                messageJson(conversationId, "nope", "iv", "TEXT", "charlie-1"))
                .statusCode());
        assertEquals(400, post("/api/messages", aliceToken,
                messageJson(conversationId, "cipher", "iv", "SYSTEM", "bad-type"))
                .statusCode());
        assertEquals(400, get("/api/messages/not-a-number", aliceToken).statusCode());
        assertEquals(404, get("/api/messages/999999999", aliceToken).statusCode());
    }

    @Test
    void addMemberLeaveKickAndDeleteFlow() throws Exception {
        long groupId = data(post("/api/conversations/group", aliceToken,
                JsonUtil.json("encryptedMeta", "group-meta")))
                .get("conversationId").getAsLong();

        HttpResponse<String> addBob = post("/api/conversations/" + groupId + "/members",
                aliceToken, "{\"userId\":" + bobId + "}");
        assertEquals(200, addBob.statusCode());
        assertEquals(1L, data(addBob).get("epoch").getAsLong());

        assertEquals(200, post("/api/conversations/" + groupId + "/members",
                aliceToken, "{\"userId\":" + charlieId + "}").statusCode());
        assertEquals(403, post("/api/conversations/" + groupId + "/members",
                bobToken, "{\"userId\":" + charlieId + "}").statusCode());
        assertEquals(403, delete("/api/conversations/" + groupId, charlieToken)
                .statusCode());

        assertEquals(200, post("/api/conversations/" + groupId + "/leave",
                bobToken, null).statusCode());
        assertEquals(403, get("/api/conversations/" + groupId, bobToken).statusCode());

        HttpResponse<String> kick = delete(
                "/api/conversations/" + groupId + "/members/" + charlieId, aliceToken);
        assertEquals(200, kick.statusCode());
        assertEquals(charlieId, data(kick).get("removedUserId").getAsLong());
        assertTrue(data(kick).get("epoch").getAsLong() >= 2L);
        assertEquals(403, get("/api/conversations/" + groupId, charlieToken).statusCode());

        assertEquals(200, delete("/api/conversations/" + groupId, aliceToken).statusCode());
        assertEquals(404, get("/api/conversations/" + groupId, aliceToken).statusCode());
    }

    @Test
    void historyFetchWithSinceDoesNotMoveTheDeliveryCursor() throws Exception {
        long conversationId = data(post("/api/conversations/direct", aliceToken,
                "{\"peerId\":" + bobId + "}")).get("conversationId").getAsLong();

        for (int i = 1; i <= 3; i++) {
            assertEquals(201, post("/api/messages", aliceToken,
                    messageJson(conversationId, "cipher-" + i, "iv-" + i, "TEXT",
                            "history-" + i)).statusCode());
        }

        HttpResponse<String> history = get(
                "/api/messages/" + conversationId + "?since=999999", bobToken);
        assertEquals(200, history.statusCode());
        assertEquals(0, data(history).getAsJsonArray("messages").size());

        HttpResponse<String> delivery = get("/api/messages/" + conversationId, bobToken);
        assertEquals(200, delivery.statusCode());
        assertEquals(3, data(delivery).getAsJsonArray("messages").size(),
                "a since= history read must not skip undelivered messages");
    }

    @Test
    void groupInviteRoutesMintJoinRotateRevokeAndRespectOwnership() throws Exception {
        long groupId = data(post("/api/conversations/group", aliceToken,
                JsonUtil.json("encryptedMeta", "invite-group")))
                .get("conversationId").getAsLong();

        HttpResponse<String> mint = post("/api/conversations/" + groupId + "/invites",
                aliceToken, "{\"expiresInMinutes\":60}");
        assertEquals(201, mint.statusCode());
        assertEquals("no-store", mint.headers().firstValue("Cache-Control").orElse(""));
        JsonObject minted = data(mint);
        assertEquals(groupId, minted.get("conversationId").getAsLong());
        String firstCode = minted.get("code").getAsString();
        assertEquals(12, firstCode.length());
        assertTrue(Instant.parse(minted.get("expiresAt").getAsString())
                .isAfter(Instant.now().plusSeconds(3_500)));

        HttpResponse<String> secondMint = post(
                "/api/conversations/" + groupId + "/invites", aliceToken,
                "{\"expiresInMinutes\":60}");
        assertEquals(201, secondMint.statusCode());
        String secondCode = data(secondMint).get("code").getAsString();

        assertEquals(404, post("/api/conversations/join", charlieToken,
                JsonUtil.json("code", firstCode)).statusCode());

        HttpResponse<String> bobJoin = post("/api/conversations/join", bobToken,
                JsonUtil.json("code", secondCode));
        assertEquals(200, bobJoin.statusCode());
        assertEquals(1L, data(bobJoin).get("epoch").getAsLong());
        assertEquals(2, data(bobJoin).getAsJsonArray("memberIds").size());

        HttpResponse<String> bobAgain = post("/api/conversations/join", bobToken,
                JsonUtil.json("code", secondCode));
        assertEquals(200, bobAgain.statusCode());
        assertEquals(1L, data(bobAgain).get("epoch").getAsLong());

        assertEquals(200, delete("/api/conversations/" + groupId + "/members/"
                + bobId, aliceToken).statusCode());
        assertEquals(404, post("/api/conversations/join", bobToken,
                JsonUtil.json("code", secondCode)).statusCode());
        assertEquals(404, post("/api/conversations/join", charlieToken,
                JsonUtil.json("code", secondCode)).statusCode());

        assertEquals(200, delete("/api/conversations/" + groupId + "/invites",
                aliceToken).statusCode());

        long ownedGroup = data(post("/api/conversations/group", aliceToken,
                JsonUtil.json("encryptedMeta", "owner-only"))).get("conversationId")
                .getAsLong();
        assertEquals(200, post("/api/conversations/" + ownedGroup + "/members",
                aliceToken, "{\"userId\":" + charlieId + "}").statusCode());
        assertEquals(403, post("/api/conversations/" + ownedGroup + "/invites",
                charlieToken, "{}").statusCode());

        long directId = data(post("/api/conversations/direct", aliceToken,
                "{\"peerId\":" + bobId + "}")).get("conversationId").getAsLong();
        assertEquals(400, post("/api/conversations/" + directId + "/invites",
                aliceToken, null).statusCode());
    }

    @Test
    void groupInviteDefaultsAndValidation() throws Exception {
        long groupId = data(post("/api/conversations/group", aliceToken,
                JsonUtil.json("encryptedMeta", "defaults"))).get("conversationId")
                .getAsLong();

        HttpResponse<String> defaultMint = post(
                "/api/conversations/" + groupId + "/invites", aliceToken, null);
        assertEquals(201, defaultMint.statusCode());
        assertTrue(Instant.parse(data(defaultMint).get("expiresAt").getAsString())
                .isAfter(Instant.now().plusSeconds(23 * 3_600)));

        assertEquals(400, post("/api/conversations/" + groupId + "/invites",
                aliceToken, "{\"expiresInMinutes\":0}").statusCode());
        assertEquals(400, post("/api/conversations/" + groupId + "/invites",
                aliceToken, "{\"expiresInMinutes\":43201}").statusCode());
        assertEquals(400, post("/api/conversations/join", bobToken,
                JsonUtil.json("code", "abc")).statusCode());
        assertEquals(404, post("/api/conversations/join", bobToken,
                JsonUtil.json("code", "ZZZZZZZZZZZZ")).statusCode());
    }

    @Test
    void chunkedInviteMintReadsExpiresInMinutes() throws Exception {
        long groupId = data(post("/api/conversations/group", aliceToken,
                JsonUtil.json("encryptedMeta", "chunked"))).get("conversationId")
                .getAsLong();
        byte[] body = "{\"expiresInMinutes\":5}".getBytes(StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(baseUrl + "/api/conversations/" + groupId + "/invites"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + aliceToken)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofInputStream(
                        () -> new ByteArrayInputStream(body)))
                .build();

        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString());

        assertEquals(201, response.statusCode());
        Instant expiresAt = Instant.parse(data(response).get("expiresAt").getAsString());
        assertTrue(expiresAt.isAfter(Instant.now().plusSeconds(4 * 60)));
        assertTrue(expiresAt.isBefore(Instant.now().plusSeconds(6 * 60)));
    }

    private Registration registerAndLogin(String username) throws Exception {
        String body = """
                {"username":"%s","password":"%s",
                 "encryptionPublicKey":"encryption-%s",
                 "identitySigningPublicKey":"signing-%s"}
                """.formatted(username, PASSWORD, username, username);
        HttpResponse<String> register = post("/api/auth/register", null, body);
        assertEquals(201, register.statusCode());
        return new Registration(data(register).get("userId").getAsLong());
    }

    private String login(String username) throws Exception {
        String body = JsonUtil.json("username", username, "password", PASSWORD);
        HttpResponse<String> login = post("/api/auth/login", null, body);
        assertEquals(200, login.statusCode());
        return data(login).get("token").getAsString();
    }

    private HttpResponse<String> post(String path, String token, String body)
            throws Exception {
        return send(path, token, "POST", body);
    }

    private HttpResponse<String> put(String path, String token, String body)
            throws Exception {
        return send(path, token, "PUT", body);
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        return send(path, token, "GET", null);
    }

    private HttpResponse<String> delete(String path, String token) throws Exception {
        return send(path, token, "DELETE", null);
    }

    private HttpResponse<String> send(String path, String token, String method,
                                      String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(10));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        builder.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonObject body(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private static JsonObject data(HttpResponse<String> response) {
        return body(response).getAsJsonObject("data");
    }

    private static String messageJson(long conversationId, String ciphertext, String iv,
                                      String messageType, String clientMsgId) {
        JsonObject object = new JsonObject();
        object.addProperty("conversationId", conversationId);
        object.addProperty("ciphertext", ciphertext);
        object.addProperty("iv", iv);
        object.addProperty("messageType", messageType);
        object.addProperty("clientMsgId", clientMsgId);
        return object.toString();
    }

    private static String uniqueUsername(String prefix) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        return prefix + "_" + suffix;
    }

    private record Registration(long userId) {
    }

    private static final class JsonUtil {
        private JsonUtil() {
        }

        static String json(String key, String value) {
            JsonObject object = new JsonObject();
            object.addProperty(key, value);
            return object.toString();
        }

        static String json(String key1, String value1, String key2, String value2) {
            JsonObject object = new JsonObject();
            object.addProperty(key1, value1);
            object.addProperty(key2, value2);
            return object.toString();
        }
    }
}
