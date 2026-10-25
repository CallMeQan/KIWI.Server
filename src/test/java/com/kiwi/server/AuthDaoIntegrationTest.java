package com.kiwi.server;

import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.AuthSessionDao;
import com.kiwi.server.dao.AuthSessionDaoImpl;
import com.kiwi.server.dao.ProfileDao;
import com.kiwi.server.dao.ProfileDaoImpl;
import com.kiwi.server.dao.UserDao;
import com.kiwi.server.dao.UserDaoImpl;
import com.kiwi.server.exception.ConflictException;
import com.kiwi.server.model.AuthSession;
import com.kiwi.server.model.Profile;
import com.kiwi.server.model.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AuthDaoIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";
    private static final String INITIAL_HASH = "bcrypt-hash-for-integration-test";

    private Database database;
    private UserDao userDao;
    private ProfileDao profileDao;
    private AuthSessionDao sessionDao;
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
        userDao = new UserDaoImpl(database);
        profileDao = new ProfileDaoImpl(database);
        sessionDao = new AuthSessionDaoImpl(database);

        String username = uniqueUsername();
        User created = database.inTransaction(connection -> {
            User inserted = userDao.insert(new User(username, INITIAL_HASH));
            profileDao.insertEmpty(inserted.getId());
            return inserted;
        });
        userId = created.getId();
        assertTrue(userId > 0, "Identity value was not returned");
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
    void registerTransactionInsertsUserAndProfile() {
        User loaded = userDao.findById(userId).orElseThrow();
        assertEquals(userId, loaded.getId());
        assertEquals(INITIAL_HASH, loaded.getPasswordHash());
        assertNotNull(loaded.getCreatedAt());
        assertFalse(loaded.isDeleted());

        User byUsername = userDao.findByUsername(loaded.getUsername()).orElseThrow();
        assertEquals(userId, byUsername.getId());
        assertTrue(userDao.existsByUsername(loaded.getUsername()));
        assertFalse(userDao.existsByUsername(loaded.getUsername() + "-missing"));

        Profile profile = profileDao.findByUserId(userId).orElseThrow();
        assertEquals(userId, profile.getUserId());
        assertNull(profile.getDisplayName());
        assertNull(profile.getAvatarBlobId());
        assertNotNull(profile.getUpdatedAt());
    }

    @Test
    void lockByIdFindsUserInsideTransaction() {
        User locked = database.inTransaction(connection ->
                userDao.lockById(userId).orElseThrow());
        assertEquals(userId, locked.getId());
        assertEquals(INITIAL_HASH, locked.getPasswordHash());
    }

    @Test
    void duplicateUsernameIsRejected() {
        User loaded = userDao.findById(userId).orElseThrow();
        assertThrows(ConflictException.class,
                () -> userDao.insert(new User(loaded.getUsername(), "other-hash")));
    }

    @Test
    void transactionRollsBackUserAndProfileTogether() {
        String rollbackUsername = uniqueUsername();

        assertThrows(IllegalStateException.class, () -> database.inTransaction(connection -> {
            User inserted = userDao.insert(new User(rollbackUsername, INITIAL_HASH));
            profileDao.insertEmpty(inserted.getId());
            throw new IllegalStateException("force rollback");
        }));

        assertFalse(userDao.existsByUsername(rollbackUsername));
        long profileCount = database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM profiles p "
                            + "JOIN users u ON u.id = p.user_id WHERE u.username = ?")) {
                statement.setString(1, rollbackUsername);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getLong(1);
                }
            }
        });
        assertEquals(0, profileCount);
    }

    @Test
    void sessionsCanBeInsertedFoundRevokedAndExpired() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        AuthSession active = new AuthSession(UUID.randomUUID(), userId,
                now, now.plus(1, ChronoUnit.HOURS));
        sessionDao.insert(active);

        AuthSession loaded = sessionDao.findById(active.getSessionId()).orElseThrow();
        assertEquals(userId, loaded.getUserId());
        assertTrue(loaded.isActive(now));

        assertTrue(sessionDao.findActive(active.getSessionId(), userId).isPresent());
        assertTrue(sessionDao.findActive(active.getSessionId(), userId + 1).isEmpty());

        assertTrue(sessionDao.revoke(active.getSessionId(), userId, now.plusSeconds(1)));
        assertNotNull(sessionDao.findById(active.getSessionId())
                .orElseThrow().getRevokedAt());
        assertTrue(sessionDao.findActive(active.getSessionId(), userId).isEmpty());

        AuthSession expired = new AuthSession(UUID.randomUUID(), userId,
                now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS));
        sessionDao.insert(expired);
        assertTrue(sessionDao.findActive(expired.getSessionId(), userId).isEmpty());
        assertEquals(1, sessionDao.deleteExpired(now));
        assertTrue(sessionDao.findById(expired.getSessionId()).isEmpty());

        AuthSession replacement = new AuthSession(UUID.randomUUID(), userId,
                now, now.plus(1, ChronoUnit.HOURS));
        sessionDao.insert(replacement);
        assertEquals(1, sessionDao.revokeAllActive(userId, now.plusSeconds(2)));
        assertTrue(sessionDao.findActive(replacement.getSessionId(), userId).isEmpty());
    }

    @Test
    void oneActiveSessionIsEnforcedByTheDatabase() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        sessionDao.insert(new AuthSession(UUID.randomUUID(), userId,
                now, now.plus(1, ChronoUnit.HOURS)));

        assertThrows(ConflictException.class, () -> sessionDao.insert(
                new AuthSession(UUID.randomUUID(), userId,
                        now, now.plus(1, ChronoUnit.HOURS))));
    }

    private static String uniqueUsername() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        return "it_" + suffix;
    }
}
