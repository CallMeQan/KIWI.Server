package com.kiwi.server;

import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class DatabaseConnectionTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    void connectsWhenIntegrationDatabaseIsConfigured() {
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
        Database db = new Database(config);

        String version = db.withConnection(conn -> {
            try (var statement = conn.createStatement();
                 var resultSet = statement.executeQuery("SELECT version()")) {
                resultSet.next();
                return resultSet.getString(1);
            }
        });

        assertNotNull(version);
        assertTrue(version.startsWith("PostgreSQL"), "Unexpected database: " + version);
    }
}
