package com.kiwi.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.kiwi.server.config.AppConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HealthSmokeTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    @TempDir
    Path uploadDir;

    @Test
    void healthAndUnknownRouteUseTheEnvelope() throws Exception {
        AppConfig config = AppConfig.of(0,
                "jdbc:postgresql://localhost:5432/mydb",
                "postgres", "test-password", JWT_SECRET, uploadDir, 1440);
        Main app = new Main(config);
        try {
            app.start();
            int port = app.getPort();
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();

            HttpResponse<String> health = client.send(
                    HttpRequest.newBuilder(uri(port, "/api/health"))
                            .timeout(Duration.ofSeconds(5))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(200, health.statusCode());
            JsonObject healthBody = JsonParser.parseString(health.body()).getAsJsonObject();
            assertTrue(healthBody.get("success").getAsBoolean());
            assertTrue(healthBody.get("message").isJsonNull());
            assertEquals("ok", healthBody.getAsJsonObject("data").get("status").getAsString());

            HttpResponse<String> missing = client.send(
                    HttpRequest.newBuilder(uri(port, "/api/does-not-exist"))
                            .timeout(Duration.ofSeconds(5))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(401, missing.statusCode());
            assertEquals("Bearer", missing.headers().firstValue("WWW-Authenticate").orElse(null));
            JsonObject missingBody = JsonParser.parseString(missing.body()).getAsJsonObject();
            assertFalse(missingBody.get("success").getAsBoolean());
            assertTrue(missingBody.get("data").isJsonNull());
            assertNotNull(missingBody.get("message").getAsString());

            HttpResponse<String> wrongMethod = client.send(
                    HttpRequest.newBuilder(uri(port, "/api/health"))
                            .timeout(Duration.ofSeconds(5))
                            .POST(HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(405, wrongMethod.statusCode());
            assertEquals("GET", wrongMethod.headers().firstValue("Allow").orElse(null));
        } finally {
            app.stop();
        }
    }

    @Test
    void missingSecretsAbortConfiguration() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> AppConfig.from(Map.of()));
        assertTrue(error.getMessage().contains("KIWI_JWT_SECRET"));

        IllegalStateException shortSecret = assertThrows(IllegalStateException.class,
                () -> AppConfig.from(Map.of(
                        "KIWI_DB_PASSWORD", "test-password",
                        "KIWI_JWT_SECRET", "short")));
        assertTrue(shortSecret.getMessage().contains("at least 32"));
    }

    @Test
    void inviteTtlDefaultsAndValidates() {
        AppConfig defaults = AppConfig.from(Map.of(
                "KIWI_DB_PASSWORD", "test-password",
                "KIWI_JWT_SECRET", JWT_SECRET));
        assertEquals(1440L, defaults.getInviteTtlMinutes());

        AppConfig custom = AppConfig.from(Map.of(
                "KIWI_DB_PASSWORD", "test-password",
                "KIWI_JWT_SECRET", JWT_SECRET,
                "KIWI_INVITE_TTL_MIN", "60"));
        assertEquals(60L, custom.getInviteTtlMinutes());

        assertThrows(IllegalArgumentException.class, () -> AppConfig.of(
                8080, "jdbc:postgresql://localhost:5432/mydb", "postgres",
                "test-password", JWT_SECRET, Path.of("."), 1440, 0));
    }

    private static URI uri(int port, String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
