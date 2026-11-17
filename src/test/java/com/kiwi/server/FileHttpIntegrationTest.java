package com.kiwi.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.DeliveryTokenDao;
import com.kiwi.server.dao.DeliveryTokenDaoImpl;
import com.kiwi.server.dao.FileAttachmentDao;
import com.kiwi.server.dao.FileAttachmentDaoImpl;
import com.kiwi.server.service.delivery.TokenHasher;
import com.kiwi.server.model.FileAttachment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FileHttpIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";
    private static final String PASSWORD = "correct horse battery staple";

    private Database database;
    private FileAttachmentDao fileAttachmentDao;
    private DeliveryTokenDao deliveryTokenDao;
    private Main app;
    private HttpClient client;
    private String baseUrl;
    private Path uploadDir;
    private String username;
    private String jwt;
    private final List<Long> fileIds = new ArrayList<>();
    private final List<String> tokenHashes = new ArrayList<>();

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

        uploadDir = Files.createTempDirectory("kiwi-file-http-");
        AppConfig config = AppConfig.of(0, url, user, password, JWT_SECRET,
                uploadDir, 1440);
        database = new Database(config);
        fileAttachmentDao = new FileAttachmentDaoImpl(database);
        deliveryTokenDao = new DeliveryTokenDaoImpl(database);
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
            for (long fileId : fileIds) {
                fileAttachmentDao.deleteById(fileId);
            }
            for (String hash : tokenHashes) {
                database.withConnection(connection -> {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "DELETE FROM delivery_tokens WHERE token_hash = ?")) {
                        statement.setString(1, hash);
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
    void fiveMebibyteUploadDownloadsByteIdentically() throws Exception {
        registerAndLogin();
        byte[] original = new byte[5 * 1024 * 1024];
        new Random(42L).nextBytes(original);

        String token = mintToken();
        HttpResponse<String> upload = upload(original, "Delivery " + token);
        assertEquals(201, upload.statusCode());
        JsonObject uploadData = json(upload).getAsJsonObject("data");
        long fileId = uploadData.get("fileId").getAsLong();
        fileIds.add(fileId);
        assertEquals(original.length, uploadData.get("size").getAsLong());

        FileAttachment row = fileAttachmentDao.findById(fileId).orElseThrow();
        assertEquals(original.length, row.getCiphertextSize());
        assertTrue(row.getStoragePath().startsWith("files/"));
        assertTrue(row.getStoragePath().endsWith(".bin"));
        assertFalse(row.getStoragePath().contains("sample"));
        assertNull(row.getLastDownloadedAt());

        Path stored = uploadDir.resolve(row.getStoragePath());
        assertArrayEquals(original, Files.readAllBytes(stored));
        assertEquals(sha256(original), sha256(Files.readAllBytes(stored)));

        HttpResponse<byte[]> download = download(fileId);
        assertEquals(200, download.statusCode());
        assertEquals("application/octet-stream",
                download.headers().firstValue("Content-Type").orElse(null));
        assertEquals(String.valueOf(original.length),
                download.headers().firstValue("Content-Length").orElse(null));
        assertEquals("no-store",
                download.headers().firstValue("Cache-Control").orElse(null));
        assertEquals("nosniff",
                download.headers().firstValue("X-Content-Type-Options").orElse(null));
        assertEquals("attachment",
                download.headers().firstValue("Content-Disposition").orElse(null));
        assertArrayEquals(original, download.body());

        assertNotNull(waitForDownloaded(fileId).getLastDownloadedAt());
    }

    @Test
    void tokenIsSingleUseAndInvalidTokensReturnGeneric401() throws Exception {
        registerAndLogin();
        String token = mintToken();
        HttpResponse<String> first = upload(new byte[]{1, 2, 3}, "Delivery " + token);
        assertEquals(201, first.statusCode());
        fileIds.add(json(first).getAsJsonObject("data").get("fileId").getAsLong());

        HttpResponse<String> replay = upload(new byte[]{4}, "Delivery " + token);
        assertEquals(401, replay.statusCode());
        assertEquals("Invalid delivery token",
                json(replay).get("message").getAsString());
        assertTrue(replay.headers().firstValue("WWW-Authenticate").isEmpty());

        HttpResponse<String> missing = upload(new byte[]{4}, null);
        assertEquals(401, missing.statusCode());
        assertFalse(json(missing).get("success").getAsBoolean());

        HttpResponse<String> malformed = upload(new byte[]{4}, "Delivery short");
        assertEquals(401, malformed.statusCode());

        String expiredToken = "C".repeat(43);
        deliveryTokenDao.insert(TokenHasher.hash(expiredToken),
                Instant.now().minus(20, ChronoUnit.MINUTES),
                Instant.now().minus(10, ChronoUnit.MINUTES));
        tokenHashes.add(TokenHasher.hash(expiredToken));
        assertEquals(401,
                upload(new byte[]{4}, "Delivery " + expiredToken).statusCode());
    }

    @Test
    void emptyAndDeclaredOversizeUploadsLeaveNoFile() throws Exception {
        registerAndLogin();

        String emptyToken = mintToken();
        HttpResponse<String> empty = upload(new byte[0], "Delivery " + emptyToken);
        assertEquals(400, empty.statusCode());
        assertEquals(0, storedFiles().length);
        assertNotNull(usedAt(TokenHasher.hash(emptyToken)));

        String oversizedToken = mintToken();
        assertEquals(413, rawDeclaredLengthUpload(oversizedToken,
                AppConfig.MAX_FILE_BYTES + 1));
        assertEquals(0, storedFiles().length);
        assertNull(usedAt(TokenHasher.hash(oversizedToken)));
    }

    @Test
    void downloadRejectsMissingUnsafeAndMalformedTargets() throws Exception {
        registerAndLogin();

        assertEquals(404, download(Long.MAX_VALUE).statusCode());
        assertEquals(401, unauthenticatedDownload(1L).statusCode());
        assertEquals(400, get("/api/files/not-a-number", bearer()).statusCode());

        FileAttachment missingBlob = new FileAttachment();
        missingBlob.setStoragePath("files/missing-" + UUID.randomUUID() + ".bin");
        missingBlob.setCiphertextSize(1L);
        FileAttachment inserted = fileAttachmentDao.insert(missingBlob);
        fileIds.add(inserted.getFileId());
        assertEquals(404, download(inserted.getFileId()).statusCode());

        FileAttachment unsafe = new FileAttachment();
        unsafe.setStoragePath("../escape.bin");
        unsafe.setCiphertextSize(1L);
        FileAttachment unsafeInserted = fileAttachmentDao.insert(unsafe);
        fileIds.add(unsafeInserted.getFileId());
        assertEquals(404, download(unsafeInserted.getFileId()).statusCode());

        HttpResponse<String> wrongMethod = post("/api/files/" + inserted.getFileId(),
                "Bearer " + jwt, HttpRequest.BodyPublishers.noBody());
        assertEquals(405, wrongMethod.statusCode());
        assertEquals("GET", wrongMethod.headers().firstValue("Allow").orElse(null));
    }

    private void registerAndLogin() throws Exception {
        username = "fh_" + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 24);
        HttpResponse<String> register = postJson("/api/auth/register",
                Map.of("username", username, "password", PASSWORD,
                        "encryptionPublicKey", "encryption-" + username,
                        "identitySigningPublicKey", "signing-" + username));
        assertEquals(201, register.statusCode());
        HttpResponse<String> login = postJson("/api/auth/login",
                Map.of("username", username, "password", PASSWORD));
        assertEquals(200, login.statusCode());
        jwt = json(login).getAsJsonObject("data").get("token").getAsString();
    }

    private String bearer() {
        return "Bearer " + jwt;
    }

    private String mintToken() throws Exception {
        HttpResponse<String> response = post("/api/files/token", bearer(),
                HttpRequest.BodyPublishers.noBody());
        assertEquals(201, response.statusCode());
        String token = json(response).getAsJsonObject("data").get("token").getAsString();
        tokenHashes.add(TokenHasher.hash(token));
        return token;
    }

    private HttpResponse<String> upload(byte[] body, String authorization)
            throws Exception {
        return post("/api/files", authorization,
                HttpRequest.BodyPublishers.ofByteArray(body));
    }

    private HttpResponse<String> post(String path, String authorization,
                                      HttpRequest.BodyPublisher body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/octet-stream")
                .POST(body);
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<byte[]> download(long fileId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(baseUrl + "/api/files/" + fileId))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", bearer())
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<String> unauthenticatedDownload(long fileId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(baseUrl + "/api/files/" + fileId))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String authorization) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(5))
                .header("Authorization", authorization)
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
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

    private int rawDeclaredLengthUpload(String token, long declaredLength)
            throws IOException {
        try (Socket socket = new Socket("127.0.0.1", app.getPort())) {
            socket.setSoTimeout(10_000);
            String request = "POST /api/files HTTP/1.1\r\n"
                    + "Host: 127.0.0.1\r\n"
                    + "Authorization: Delivery " + token + "\r\n"
                    + "Content-Type: application/octet-stream\r\n"
                    + "Content-Length: " + declaredLength + "\r\n"
                    + "Connection: close\r\n"
                    + "\r\n";
            OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();

            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), StandardCharsets.US_ASCII));
            String statusLine = reader.readLine();
            assertNotNull(statusLine);
            return Integer.parseInt(statusLine.split(" ")[1]);
        }
    }

    private FileAttachment waitForDownloaded(long fileId) throws InterruptedException {
        FileAttachment row = null;
        for (int i = 0; i < 100; i++) {
            row = fileAttachmentDao.findById(fileId).orElseThrow();
            if (row.getLastDownloadedAt() != null) {
                return row;
            }
            Thread.sleep(20L);
        }
        return row;
    }

    private Instant usedAt(String hash) {        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT used_at FROM delivery_tokens WHERE token_hash = ?")) {
                statement.setString(1, hash);
                try (var resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        return null;
                    }
                    return com.kiwi.server.util.JdbcUtil.toInstant(
                            resultSet.getObject("used_at",
                                    java.time.OffsetDateTime.class));
                }
            }
        });
    }

    private Path[] storedFiles() throws IOException {
        Path filesDir = uploadDir.resolve("files");
        if (Files.notExists(filesDir)) {
            return new Path[0];
        }
        try (var paths = Files.list(filesDir)) {
            return paths.toArray(Path[]::new);
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        return java.util.HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static JsonObject json(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }
}
