package com.kiwi.server.dao;

import com.kiwi.server.config.Database;
import com.kiwi.server.exception.ConflictException;
import com.kiwi.server.model.User;
import com.kiwi.server.util.JdbcUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;

public final class UserDaoImpl implements UserDao {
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
        this.database = database;
    }

    @Override
    public User insert(User user) {
        return database.withConnection(conn -> insertRow(conn, user));
    }

    @Override
    public Optional<User> findById(long userId) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(FIND_BY_ID_SQL)) {
                statement.setLong(1, userId);
                return findOne(statement);
            }
        });
    }

    @Override
    public Optional<User> findByUsername(String username) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(FIND_BY_USERNAME_SQL)) {
                statement.setString(1, username);
                return findOne(statement);
            }
        });
    }

    @Override
    public boolean existsByUsername(String username) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(EXISTS_BY_USERNAME_SQL)) {
                statement.setString(1, username);
                return hasRow(statement);
            }
        });
    }

    @Override
    public Optional<User> lockById(long userId) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(LOCK_BY_ID_SQL)) {
                statement.setLong(1, userId);
                return findOne(statement);
            }
        });
    }

    private static User insertRow(Connection conn, User user) throws SQLException {
        try (PreparedStatement statement = conn.prepareStatement(INSERT_SQL)) {
            statement.setString(1, user.getUsername());
            statement.setString(2, user.getPasswordHash());
            return readInserted(statement, user);
        } catch (SQLException e) {
            if (!JdbcUtil.UNIQUE_VIOLATION.equals(e.getSQLState())) {
                throw e;
            }
            throw new ConflictException("Username already exists");
        }
    }

    private static User readInserted(PreparedStatement statement, User user)
            throws SQLException {
        try (ResultSet resultSet = statement.executeQuery()) {
            if (!resultSet.next()) {
                throw new SQLException("User insert did not return a row");
            }
            user.setId(resultSet.getLong("id"));
            user.setCreatedAt(JdbcUtil.toInstant(
                    resultSet.getObject("created_at", OffsetDateTime.class)));
            return user;
        }
    }

    private static Optional<User> findOne(PreparedStatement statement) throws SQLException {
        try (ResultSet resultSet = statement.executeQuery()) {
            return resultSet.next()
                    ? Optional.of(mapUser(resultSet))
                    : Optional.empty();
        }
    }

    private static boolean hasRow(PreparedStatement statement) throws SQLException {
        try (ResultSet resultSet = statement.executeQuery()) {
            return resultSet.next();
        }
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
