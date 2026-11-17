package com.kiwi.server.auth;

import com.kiwi.server.auth.records.LoginResult;
import com.kiwi.server.auth.records.UserAccount;
import com.kiwi.server.auth.services.BCryptPasswordHasher;
import com.kiwi.server.auth.services.JwtTokenService;
import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.AuthSessionDao;
import com.kiwi.server.dao.AuthSessionDaoImpl;
import com.kiwi.server.dao.KeyBundleDao;
import com.kiwi.server.dao.KeyBundleDaoImpl;
import com.kiwi.server.dao.ProfileDao;
import com.kiwi.server.dao.ProfileDaoImpl;
import com.kiwi.server.dao.UserDao;
import com.kiwi.server.dao.UserDaoImpl;
import com.kiwi.server.exception.ConflictException;
import com.kiwi.server.exception.UnauthorizedException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AuthServiceIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String ENCRYPTION_KEY = "encryption-public-key";
    private static final String SIGNING_KEY = "identity-signing-public-key";

    private Database database;
    private UserDao userDao;
    private ProfileDao profileDao;
    private AuthSessionDao sessionDao;
    private AuthService authService;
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
        KeyBundleDao keyBundleDao = new KeyBundleDaoImpl(database);
        authService = new AuthServiceImpl(database, userDao, profileDao, keyBundleDao,
                sessionDao, new BCryptPasswordHasher(),
                new JwtTokenService(JWT_SECRET, "kiwi-server"), 1440);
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
    void registerCreatesUserAndEmptyProfileWithoutToken() {
        String username = uniqueUsername();

        LoginResult account = register("  " + username + "  ", PASSWORD);
        userId = account.getUser().getId();

        assertTrue(userId > 0);
        assertEquals(username, account.getUser().getUsername());
        assertNotNull(account.getUser().getCreatedAt());
        assertFalse(account.getUser().isDeleted());
        UserAccount withProfile = authService.getAccount(userId);
        assertNotNull(withProfile.getProfile());
        assertEquals(userId, withProfile.getProfile().getUserId());
        assertNull(withProfile.getProfile().getDisplayName());

        User loaded = userDao.findById(userId).orElseThrow();
        assertTrue(loaded.getPasswordHash().startsWith("$2a$12$"));
        assertEquals(username, loaded.getUsername());

        UserAccount fetched = authService.getAccount(userId);
        assertEquals(username, fetched.getUser().getUsername());
        assertNotNull(fetched.getProfile());
    }

    @Test
    void duplicateUsernameIsRejected() {
        String username = uniqueUsername();
        LoginResult account = register(username, PASSWORD);
        userId = account.getUser().getId();

        assertThrows(ConflictException.class,
                () -> register(username, "another password"));
    }

    @Test
    void loginCreatesSessionAndNewLoginRevokesOldToken() {
        String username = uniqueUsername();
        userId = register(username, PASSWORD).getUser().getId();

        LoginResult first = authService.login(username, PASSWORD);
        assertEquals(userId, first.getUser().getId());
        assertEquals(username, first.getUser().getUsername());
        assertNotNull(first.getToken());
        assertNotNull(first.getSessionId());
        assertTrue(first.getExpiresAt().isAfter(first.getIssuedAt()));
        assertDoesNotThrow(() -> authService.authenticate(first.getToken()));

        LoginResult second = authService.login(username, PASSWORD);

        assertThrows(UnauthorizedException.class,
                () -> authService.authenticate(first.getToken()));
        assertDoesNotThrow(() -> authService.authenticate(second.getToken()));
    }

    @Test
    void wrongPasswordAndUnknownUserReturnTheSameMessage() {
        String username = uniqueUsername();
        userId = register(username, PASSWORD).getUser().getId();

        UnauthorizedException wrongPassword = assertThrows(UnauthorizedException.class,
                () -> authService.login(username, "wrong password"));
        UnauthorizedException unknownUser = assertThrows(UnauthorizedException.class,
                () -> authService.login(uniqueUsername(), PASSWORD));

        assertEquals(wrongPassword.getMessage(), unknownUser.getMessage());
    }

    @Test
    void logoutRevokesTheCurrentSession() {
        String username = uniqueUsername();
        userId = register(username, PASSWORD).getUser().getId();
        LoginResult login = authService.login(username, PASSWORD);

        authService.logout(userId, login.getSessionId());

        assertThrows(UnauthorizedException.class,
                () -> authService.authenticate(login.getToken()));
        assertTrue(sessionDao.findActive(login.getSessionId(), userId).isEmpty());
    }

    @Test
    void tamperedTokenIsRejectedByAuthentication() {
        String username = uniqueUsername();
        userId = register(username, PASSWORD).getUser().getId();
        String token = authService.login(username, PASSWORD).getToken();

        assertThrows(UnauthorizedException.class,
                () -> authService.authenticate(token + "tampered"));
    }

    @Test
    void deletedUserCannotLoginOrAuthenticate() {
        String username = uniqueUsername();
        userId = register(username, PASSWORD).getUser().getId();
        String token = authService.login(username, PASSWORD).getToken();

        database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE users SET deleted_at = now() WHERE id = ?")) {
                statement.setLong(1, userId);
                statement.executeUpdate();
            }
            return null;
        });

        assertThrows(UnauthorizedException.class,
                () -> authService.login(username, PASSWORD));
        assertThrows(UnauthorizedException.class,
                () -> authService.authenticate(token));
    }

    @Test
    void registrationRejectsPasswordOverBcryptLimit() {
        String username = uniqueUsername();

        assertThrows(ValidationException.class,
                () -> register(username, "a".repeat(73)));

        assertFalse(userDao.existsByUsername(username));
    }

    @Test
    void usernamesAreCaseSensitive() {
        String username = uniqueUsername();
        String uppercase = username.toUpperCase(Locale.ROOT);

        try {
            userId = register(username, PASSWORD).getUser().getId();
            LoginResult other = register(uppercase, PASSWORD);

            assertNotEquals(userId, other.getUser().getId());
            assertEquals(uppercase, other.getUser().getUsername());
            assertEquals(uppercase,
                    userDao.findByUsername(uppercase).orElseThrow().getUsername());
        } finally {
            deleteUser(uppercase);
        }
    }

    @Test
    void concurrentLoginsLeaveExactlyOneActiveSession() throws Exception {
        String username = uniqueUsername();
        userId = register(username, PASSWORD).getUser().getId();

        int attempts = 2;
        ExecutorService executor = Executors.newFixedThreadPool(attempts);
        CyclicBarrier barrier = new CyclicBarrier(attempts);
        try {
            List<Future<LoginResult>> futures = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                futures.add(executor.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return authService.login(username, PASSWORD);
                }));
            }

            List<LoginResult> results = new ArrayList<>();
            for (Future<LoginResult> future : futures) {
                results.add(future.get(20, TimeUnit.SECONDS));
            }
            assertEquals(attempts, results.size());

            long activeSessions = database.withConnection(connection -> {
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT count(*) FROM auth_sessions "
                                + "WHERE user_id = ? AND revoked_at IS NULL "
                                + "AND expires_at > now()")) {
                    statement.setLong(1, userId);
                    try (var resultSet = statement.executeQuery()) {
                        resultSet.next();
                        return resultSet.getLong(1);
                    }
                }
            });
            assertEquals(1, activeSessions);

            int validTokens = 0;
            for (LoginResult result : results) {
                try {
                    authService.authenticate(result.getToken());
                    validTokens++;
                } catch (UnauthorizedException expected) {
                    // The other login committed last and revoked this session.
                }
            }
            assertEquals(1, validTokens);
        } finally {
            executor.shutdownNow();
        }
    }

    private void deleteUser(String username) {
        if (database == null) {
            return;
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

    private LoginResult register(String username, String password) {
        return authService.register(username, password, ENCRYPTION_KEY, SIGNING_KEY);
    }

    private static String uniqueUsername() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        return "it_" + suffix;
    }
}
