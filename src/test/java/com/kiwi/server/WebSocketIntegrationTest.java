package com.kiwi.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class WebSocketIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";
    private static final String PASSWORD = "correct horse battery staple";

    private AppConfig config;
    private Database database;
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
    private WsClient aliceWs;
    private WsClient bobWs;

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

        aliceName = uniqueUsername("alice");
        bobName = uniqueUsername("bob");
        charlieName = uniqueUsername("charlie");
        Registration alice = registerAndLogin(aliceName);
        Registration bob = registerAndLogin(bobName);
        Registration charlie = registerAndLogin(charlieName);
        aliceId = alice.userId;
        bobId = bob.userId;
        charlieId = charlie.userId;
        aliceToken = alice.token;
        bobToken = bob.token;
        charlieToken = charlie.token;
    }

    @AfterEach
    void tearDown() {
        closeQuietly(aliceWs);
        closeQuietly(bobWs);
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
    void relaysOpaqueMessageAcksAndAnswersPing() throws Exception {
        long conversationId = createDirect();
        aliceWs = connect(aliceToken);
        bobWs = connect(bobToken);

        String ciphertext = "  ws-cipher\n+/=  ";
        String iv = "ws-iv+/=";
        aliceWs.send(message(conversationId, ciphertext, iv, "TEXT", "ws-1"));

        JsonObject ack = aliceWs.await("ACK", 5);
        assertNotNull(ack);
        assertEquals("ws-1", ack.get("clientMsgId").getAsString());
        assertFalse(ack.get("duplicate").getAsBoolean());

        JsonObject pushed = bobWs.await("MESSAGE", 5);
        assertNotNull(pushed);
        assertEquals(ciphertext, pushed.get("ciphertext").getAsString());
        assertEquals(iv, pushed.get("iv").getAsString());
        assertEquals(ack.get("messageId").getAsLong(), pushed.get("messageId").getAsLong());
        assertEquals(aliceId, pushed.get("senderId").getAsLong());
        assertEquals(ack.get("messageId").getAsLong(), ack.get("sequence").getAsLong());

        aliceWs.send("{\"type\":\"PING\"}");
        assertNotNull(aliceWs.await("PONG", 5));

        aliceWs.send(message(conversationId, "different", "different-iv", "TEXT", "ws-1"));
        JsonObject duplicateAck = aliceWs.await("ACK", 5);
        assertNotNull(duplicateAck);
        assertTrue(duplicateAck.get("duplicate").getAsBoolean());
        assertEquals(ack.get("messageId").getAsLong(),
                duplicateAck.get("messageId").getAsLong());
        assertNull(bobWs.await("MESSAGE", 1));

        aliceWs.send("{\"type\":\"NOPE\"}");
        JsonObject error = aliceWs.await("ERROR", 5);
        assertNotNull(error);

        assertEquals(426, get("/ws", null).statusCode());
    }

    @Test
    void invalidTokenClosesWith1008() throws Exception {
        aliceWs = connectRaw("not-a-token");
        assertTrue(aliceWs.awaitClose(5));
        assertEquals(1008, aliceWs.closeCode());
    }

    @Test
    void secondLoginClosesTheOldSocket() throws Exception {
        aliceWs = connect(aliceToken);
        String secondToken = login(aliceName);
        assertFalse(secondToken.isBlank());
        assertTrue(aliceWs.awaitClose(5));
        assertEquals(1008, aliceWs.closeCode());
    }

    @Test
    void kickedMemberCannotSendOverWebSocket() throws Exception {
        long groupId = createGroup();
        assertEquals(200, post("/api/conversations/" + groupId + "/members",
                aliceToken, "{\"userId\":" + bobId + "}").statusCode());

        aliceWs = connect(aliceToken);
        bobWs = connect(bobToken);
        assertEquals(200, delete("/api/conversations/" + groupId + "/members/" + bobId,
                aliceToken).statusCode());

        assertNotNull(bobWs.await("CONVERSATION_REMOVED", 5));
        bobWs.send(message(groupId, "cipher", "iv", "TEXT", "kicked-1", 0L));
        JsonObject error = bobWs.await("ERROR", 5);
        assertNotNull(error);
    }

    @Test
    void senderKeyPushGoesOnlyToRecipient() throws Exception {
        long groupId = createGroup();
        addMember(groupId, bobId);
        addMember(groupId, charlieId);

        aliceWs = connect(aliceToken);
        bobWs = connect(bobToken);
        WsClient charlieWs = connect(charlieToken);
        try {
            aliceWs.send(message(groupId, "package", "iv", "SENDER_KEY", "sk-1",
                    0L, bobId));

            JsonObject ack = aliceWs.await("ACK", 5);
            assertNotNull(ack);
            JsonObject pushed = bobWs.await("MESSAGE", 5);
            assertNotNull(pushed);
            assertEquals("SENDER_KEY", pushed.get("messageType").getAsString());
            assertEquals(bobId, pushed.get("recipientId").getAsLong());
            assertEquals(aliceId, pushed.get("senderId").getAsLong());
            assertNull(charlieWs.await("MESSAGE", 1),
                    "a sender-key package must never reach a non-recipient");
        } finally {
            closeQuietly(charlieWs);
        }
    }

    private void addMember(long groupId, long userId) throws Exception {
        HttpResponse<String> added = post("/api/conversations/" + groupId + "/members",
                aliceToken, "{\"userId\":" + userId + "}");
        assertEquals(200, added.statusCode());
        assertEquals(groupId, data(added).get("conversationId").getAsLong());
    }

    private long createDirect() throws Exception {
        return data(post("/api/conversations/direct", aliceToken,
                "{\"peerId\":" + bobId + "}")).get("conversationId").getAsLong();
    }

    private long createGroup() throws Exception {
        return data(post("/api/conversations/group", aliceToken,
                json("encryptedMeta", "group-meta"))).get("conversationId").getAsLong();
    }

    private WsClient connect(String token) throws Exception {
        return connectRaw(token);
    }

    private WsClient connectRaw(String token) throws Exception {
        WsClient listener = new WsClient();
        WebSocket socket = client.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(URI.create("ws://127.0.0.1:" + app.getPort()
                        + "/ws?token=" + token), listener)
                .get(5, TimeUnit.SECONDS);
        listener.attach(socket);
        return listener;
    }

    private Registration registerAndLogin(String username) throws Exception {
        JsonObject registration = new JsonObject();
        registration.addProperty("username", username);
        registration.addProperty("password", PASSWORD);
        registration.addProperty("encryptionPublicKey", "encryption-" + username);
        registration.addProperty("identitySigningPublicKey", "signing-" + username);
        HttpResponse<String> register = post("/api/auth/register", null,
                registration.toString());
        assertEquals(201, register.statusCode());
        long userId = data(register).get("userId").getAsLong();
        return new Registration(userId, login(username));
    }

    private String login(String username) throws Exception {
        HttpResponse<String> login = post("/api/auth/login", null,
                json("username", username, "password", PASSWORD));
        assertEquals(200, login.statusCode());
        return data(login).get("token").getAsString();
    }

    private HttpResponse<String> post(String path, String token, String body)
            throws Exception {
        return send(path, token, "POST", body);
    }

    private HttpResponse<String> delete(String path, String token) throws Exception {
        return send(path, token, "DELETE", null);
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        return send(path, token, "GET", null);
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

    private static String message(long conversationId, String ciphertext, String iv,
                                  String type, String clientMsgId) {
        return message(conversationId, ciphertext, iv, type, clientMsgId, null, null);
    }

    private static String message(long conversationId, String ciphertext, String iv,
                                  String type, String clientMsgId, Long epoch) {
        return message(conversationId, ciphertext, iv, type, clientMsgId, epoch, null);
    }

    private static String message(long conversationId, String ciphertext, String iv,
                                  String type, String clientMsgId, Long epoch,
                                  Long recipientId) {
        JsonObject object = new JsonObject();
        object.addProperty("type", "MESSAGE");
        object.addProperty("conversationId", conversationId);
        object.addProperty("ciphertext", ciphertext);
        object.addProperty("iv", iv);
        object.addProperty("messageType", type);
        object.addProperty("clientMsgId", clientMsgId);
        if (epoch != null) {
            object.addProperty("epoch", epoch);
        }
        if (recipientId != null) {
            object.addProperty("recipientId", recipientId);
        }
        return object.toString();
    }

    private static String json(String key, String value) {
        JsonObject object = new JsonObject();
        object.addProperty(key, value);
        return object.toString();
    }

    private static String json(String key1, String value1, String key2, String value2) {
        JsonObject object = new JsonObject();
        object.addProperty(key1, value1);
        object.addProperty(key2, value2);
        return object.toString();
    }

    private static String uniqueUsername(String prefix) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        return prefix + "_" + suffix;
    }

    private static void closeQuietly(WsClient ws) {
        if (ws != null) {
            ws.close();
        }
    }

    private record Registration(long userId, String token) {
    }

    private static final class WsClient implements WebSocket.Listener {
        private final BlockingQueue<JsonObject> messages = new LinkedBlockingQueue<>();
        private final CountDownLatch closed = new CountDownLatch(1);
        private volatile int closeCode = -1;
        private volatile WebSocket socket;

        void attach(WebSocket socket) {
            this.socket = socket;
        }

        void send(String text) {
            socket.sendText(text, true);
        }

        JsonObject await(String type, int seconds) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
            while (System.nanoTime() < deadline) {
                JsonObject message = messages.poll(100, TimeUnit.MILLISECONDS);
                if (message == null) {
                    continue;
                }
                if (type.equals(message.get("type").getAsString())) {
                    return message;
                }
            }
            return null;
        }

        boolean awaitClose(int seconds) throws InterruptedException {
            return closed.await(seconds, TimeUnit.SECONDS);
        }

        int closeCode() {
            return closeCode;
        }

        void close() {
            if (socket != null) {
                try {
                    socket.sendClose(WebSocket.NORMAL_CLOSURE, "done");
                } catch (RuntimeException ignored) {
                    // Already closed.
                }
            }
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            attach(webSocket);
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data,
                                         boolean last) {
            if (last) {
                messages.add(JsonParser.parseString(data.toString()).getAsJsonObject());
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode,
                                          String reason) {
            closeCode = statusCode;
            closed.countDown();
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            closed.countDown();
        }
    }
}
