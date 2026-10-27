package com.kiwi.server;

import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.KeyBundleDao;
import com.kiwi.server.dao.KeyBundleDaoImpl;
import com.kiwi.server.dao.UserDao;
import com.kiwi.server.dao.UserDaoImpl;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.model.KeyBundle;
import com.kiwi.server.model.User;
import com.kiwi.server.service.KeyService;
import com.kiwi.server.service.KeyServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class KeyBundleIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private Database database;
    private KeyService keyService;
    private long userId;

    @BeforeEach
    void setUp() {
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
        KeyBundleDao keyBundleDao = new KeyBundleDaoImpl(database);
        keyService = new KeyServiceImpl(keyBundleDao);
        UserDao userDao = new UserDaoImpl(database);

        User created = userDao.insert(new User(uniqueUsername(), "hash"));
        userId = created.getId();
    }

    @AfterEach
    void tearDown() {
        if (database == null || userId <= 0) {
            return;
        }
        database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement("DELETE FROM users WHERE id = ?")) {
                statement.setLong(1, userId);
                statement.executeUpdate();
            }
            return null;
        });
    }

    @Test
    void uploadStoresExactStringsAndReplacesTheWholeBundle() throws Exception {
        KeyBundle first = keyService.upload(userId,
                "  identity-key  ", "signed-pre-key+/=", "signature-value");

        assertEquals(userId, first.getUserId());
        assertEquals("  identity-key  ", first.getIdentityKey());
        assertEquals("signed-pre-key+/=", first.getSignedPreKey());
        assertEquals("signature-value", first.getPreKeySignature());
        Instant firstUpdatedAt = first.getUpdatedAt();

        Thread.sleep(10L);
        KeyBundle second = keyService.upload(userId,
                "identity-2", "signed-2", "signature-2");

        assertEquals("identity-2", second.getIdentityKey());
        assertEquals("signed-2", second.getSignedPreKey());
        assertEquals("signature-2", second.getPreKeySignature());
        assertTrue(second.getUpdatedAt().isAfter(firstUpdatedAt));

        KeyBundle fetched = keyService.get(userId);
        assertEquals("identity-2", fetched.getIdentityKey());
        assertEquals("signed-2", fetched.getSignedPreKey());
        assertEquals("signature-2", fetched.getPreKeySignature());
        assertEquals(second.getUpdatedAt(), fetched.getUpdatedAt());
        assertEquals(1, countBundles());
    }

    @Test
    void missingBundleReturnsNotFound() {
        assertThrows(NotFoundException.class, () -> keyService.get(userId));
        assertThrows(NotFoundException.class, () -> keyService.get(userId + 1_000_000L));
    }

    @Test
    void softDeletedUserReturnsNotFound() {
        keyService.upload(userId, "identity", "signed", "signature");
        database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE users SET deleted_at = now() WHERE id = ?")) {
                statement.setLong(1, userId);
                statement.executeUpdate();
            }
            return null;
        });

        assertThrows(NotFoundException.class, () -> keyService.get(userId));
    }

    private long countBundles() {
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

    private static String uniqueUsername() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        return "kb_" + suffix;
    }
}
