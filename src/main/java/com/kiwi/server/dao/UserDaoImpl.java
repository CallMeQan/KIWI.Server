package com.kiwi.server.dao;

import com.kiwi.server.config.Database;
import com.kiwi.server.exception.ConflictException;
import com.kiwi.server.model.User;
import com.kiwi.server.util.JdbcUtil;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class UserDaoImpl implements UserDao {
    private static final Logger logger = LoggerFactory.getLogger(UserDaoImpl.class);
    private static final String INSERT_SQL =
            "INSERT INTO users (username, password_hash) VALUES (?, ?) "
                    + "RETURNING id, created_at";
    private static final String FIND_BY_ID_SQL =
            "SELECT id, username, password_hash, created_at, deleted_at "
                    + "FROM users WHERE id = ?";
    private static final String FIND_BY_USERNAME_SQL =
            "SELECT id, username, password_hash, created_at, deleted_at "
                    + "FROM users WHERE username = ?";
    private static final String LOCK_BY_ID_SQL =
            "SELECT id, username, password_hash, created_at, deleted_at "
                    + "FROM users WHERE id = ? FOR UPDATE";
    private static final String EXISTS_BY_USERNAME_SQL =
            "SELECT 1 FROM users WHERE username = ? LIMIT 1";

    private final Database database;

    public UserDaoImpl(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public User insert(User user) {
        Objects.requireNonNull(user, "user");
        logger.debug("Inserting user row");
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(INSERT_SQL)) {
                statement.setString(1, user.getUsername());
                statement.setString(2, user.getPasswordHash());
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        throw new SQLException("User insert did not return a row");
                    }
                    user.setId(resultSet.getLong("id"));
                    user.setCreatedAt(JdbcUtil.toInstant(
                            resultSet.getObject("created_at", OffsetDateTime.class)));
                    logger.debug("Inserted user userId={}", user.getId());
                    return user;
                }
            } catch (SQLException e) {
                if (JdbcUtil.UNIQUE_VIOLATION.equals(e.getSQLState())) {
                    throw new ConflictException("Username already exists");
                }
                throw e;
            }
        });
    }

    @Override
    public Optional<User> findById(long userId) {
        logger.debug("Finding user userId={}", userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(FIND_BY_ID_SQL)) {
                statement.setLong(1, userId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapUser(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    @Override
    public Optional<User> findByUsername(String username) {
        Objects.requireNonNull(username, "username");
        logger.debug("Finding user by username");
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_BY_USERNAME_SQL)) {
                statement.setString(1, username);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapUser(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    @Override
    public boolean existsByUsername(String username) {
        Objects.requireNonNull(username, "username");
        logger.debug("Checking username existence");
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(EXISTS_BY_USERNAME_SQL)) {
                statement.setString(1, username);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next();
                }
            }
        });
    }

    @Override
    public Optional<User> lockById(long userId) {
        logger.debug("Locking user row userId={}", userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(LOCK_BY_ID_SQL)) {
                statement.setLong(1, userId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapUser(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    private static User mapUser(ResultSet resultSet) throws SQLException {
        User user = new User();
        user.setId(resultSet.getLong("id"));
        user.setUsername(resultSet.getString("username"));
        user.setPasswordHash(resultSet.getString("password_hash"));
        user.setCreatedAt(JdbcUtil.toInstant(
                resultSet.getObject("created_at", OffsetDateTime.class)));
        user.setDeletedAt(JdbcUtil.toInstant(
                resultSet.getObject("deleted_at", OffsetDateTime.class)));
        return user;
    }
}
