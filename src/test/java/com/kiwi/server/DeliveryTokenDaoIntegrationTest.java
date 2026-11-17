package com.kiwi.server;

import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.DeliveryTokenDao;
import com.kiwi.server.dao.DeliveryTokenDaoImpl;
import com.kiwi.server.service.delivery.TokenHasher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class DeliveryTokenDaoIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private Database database;
    private DeliveryTokenDao deliveryTokenDao;
    private final List<String> tokenHashes = new ArrayList<>();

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
        deliveryTokenDao = new DeliveryTokenDaoImpl(database);
    }

    @AfterEach
    void tearDown() {
        if (database == null) {
            return;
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
    }

    @Test
    void firstConsumeWinsAndReplayFails() {
        String hash = insertToken(Instant.now(), Instant.now().plus(10, ChronoUnit.MINUTES));

        assertTrue(deliveryTokenDao.consume(hash));
        assertNotNull(usedAt(hash));
        assertFalse(deliveryTokenDao.consume(hash));
        assertNotNull(usedAt(hash));
    }

    @Test
    void expiredTokenCannotBeConsumed() {
        Instant now = Instant.now();
        String hash = insertToken(now.minus(20, ChronoUnit.MINUTES),
                now.minus(10, ChronoUnit.MINUTES));

        assertFalse(deliveryTokenDao.consume(hash));
    }

    @Test
    void sixteenConcurrentConsumesProduceExactlyOneSuccess() throws Exception {
        String hash = insertToken(Instant.now(), Instant.now().plus(10, ChronoUnit.MINUTES));
        int workers = 16;
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try {
            for (int i = 0; i < workers; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    return deliveryTokenDao.consume(hash);
                }));
            }
            start.countDown();

            int successes = 0;
            for (Future<Boolean> result : results) {
                if (result.get()) {
                    successes++;
                }
            }
            assertEquals(1, successes);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void deleteExpiredRemovesOnlyExpiredRows() {
        Instant now = Instant.now();
        String expired = insertToken(now.minus(20, ChronoUnit.MINUTES),
                now.minus(10, ChronoUnit.MINUTES));
        String active = insertToken(now, now.plus(10, ChronoUnit.MINUTES));

        assertTrue(deliveryTokenDao.deleteExpired(now) >= 1);

        assertEquals(0, countRows(expired));
        assertEquals(1, countRows(active));
    }

    @Test
    void tokenAndFileTablesHaveNoUploaderAttribution() {
        long count = database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM information_schema.columns "
                            + "WHERE table_schema = current_schema() "
                            + "AND ((table_name = 'delivery_tokens' AND column_name = 'user_id') "
                            + "OR (table_name = 'file_attachments' AND column_name = 'uploader_id'))")) {
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getLong(1);
                }
            }
        });

        assertEquals(0L, count);
    }

    private String insertToken(Instant issuedAt, Instant expiresAt) {
        String rawToken = UUID.randomUUID().toString().replace("-", "");
        String hash = TokenHasher.hash(rawToken);
        tokenHashes.add(hash);
        deliveryTokenDao.insert(hash, issuedAt, expiresAt);
        return hash;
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

    private long countRows(String hash) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM delivery_tokens WHERE token_hash = ?")) {
                statement.setString(1, hash);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getLong(1);
                }
            }
        });
    }
}
