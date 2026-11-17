package com.kiwi.server;

import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.UserDao;
import com.kiwi.server.dao.UserDaoImpl;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.User;
import com.kiwi.server.service.UserSearchResult;
import com.kiwi.server.service.UserService;
import com.kiwi.server.service.UserServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class UserServiceIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private Database database;
    private UserService service;
    private long userId;
    private String username;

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

        database = new Database(AppConfig.of(0, url, user, password, JWT_SECRET,
                Path.of("."), 1440));
        UserDao userDao = new UserDaoImpl(database);
        service = new UserServiceImpl(userDao);
        username = uniqueUsername();
        userId = userDao.insert(new User(username, "hash")).getId();
    }

    @AfterEach
    void tearDown() {
        if (database == null) {
            return;
        }
        database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM users WHERE id = ?")) {
                statement.setLong(1, userId);
                statement.executeUpdate();
            }
            return null;
        });
    }

    @Test
    void findsExactUsername() {
        UserSearchResult result = service.searchByUsername(username);

        assertEquals(userId, result.getUserId());
        assertEquals(username, result.getUsername());
    }

    @Test
    void trimsTheQuery() {
        assertEquals(userId, service.searchByUsername("  " + username + "  ").getUserId());
    }

    @Test
    void missingUsernameReturnsNotFound() {
        assertThrows(NotFoundException.class,
                () -> service.searchByUsername(uniqueUsername()));
    }

    @Test
    void matchIsCaseSensitive() {
        assertThrows(NotFoundException.class,
                () -> service.searchByUsername(username.toUpperCase()));
    }

    @Test
    void softDeletedUserReturnsNotFound() {
        database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE users SET deleted_at = now() WHERE id = ?")) {
                statement.setLong(1, userId);
                statement.executeUpdate();
            }
            return null;
        });

        assertThrows(NotFoundException.class, () -> service.searchByUsername(username));
    }

    @Test
    void rejectsBlankAndOversizedQueries() {
        assertThrows(ValidationException.class, () -> service.searchByUsername(null));
        assertThrows(ValidationException.class, () -> service.searchByUsername("  "));
        assertThrows(ValidationException.class,
                () -> service.searchByUsername("x".repeat(101)));
    }

    private static String uniqueUsername() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        return "search_" + suffix;
    }
}
