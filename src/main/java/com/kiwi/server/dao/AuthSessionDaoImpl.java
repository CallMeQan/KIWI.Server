package com.kiwi.server.dao;

import com.kiwi.server.config.Database;
import com.kiwi.server.exception.ConflictException;
import com.kiwi.server.model.AuthSession;
import com.kiwi.server.util.JdbcUtil;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AuthSessionDaoImpl implements AuthSessionDao {
    private static final Logger logger = LoggerFactory.getLogger(AuthSessionDaoImpl.class);
    private static final String INSERT_SQL =
            "INSERT INTO auth_sessions "
                    + "(session_id, user_id, created_at, expires_at, revoked_at) "
                    + "VALUES (?, ?, ?, ?, ?)";
    private static final String FIND_BY_ID_SQL =
            "SELECT session_id, user_id, created_at, expires_at, revoked_at "
                    + "FROM auth_sessions WHERE session_id = ?";
    private static final String FIND_ACTIVE_SQL =
            "SELECT session_id, user_id, created_at, expires_at, revoked_at "
                    + "FROM auth_sessions "
                    + "WHERE session_id = ? AND user_id = ? "
                    + "AND revoked_at IS NULL AND expires_at > now()";
    private static final String FIND_ACTIVE_BY_USER_SQL =
            "SELECT session_id, user_id, created_at, expires_at, revoked_at "
                    + "FROM auth_sessions "
                    + "WHERE user_id = ? AND revoked_at IS NULL AND expires_at > now() "
                    + "ORDER BY created_at DESC LIMIT 1";
    private static final String REVOKE_ALL_ACTIVE_SQL =
            "UPDATE auth_sessions SET revoked_at = ? "
                    + "WHERE user_id = ? AND revoked_at IS NULL";
    private static final String REVOKE_ONE_SQL =
            "UPDATE auth_sessions SET revoked_at = ? "
                    + "WHERE session_id = ? AND user_id = ? AND revoked_at IS NULL";
    private static final String DELETE_EXPIRED_SQL =
            "DELETE FROM auth_sessions WHERE expires_at < ?";

    private final Database database;

    public AuthSessionDaoImpl(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public void insert(AuthSession session) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(session.getSessionId(), "sessionId");
        Objects.requireNonNull(session.getExpiresAt(), "expiresAt");
        logger.debug("Inserting auth session userId={}", session.getUserId());

        Instant createdAt = session.getCreatedAt() == null
                ? Instant.now()
                : session.getCreatedAt();
        session.setCreatedAt(createdAt);

        database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(INSERT_SQL)) {
                statement.setObject(1, session.getSessionId());
                statement.setLong(2, session.getUserId());
                JdbcUtil.setInstant(statement, 3, createdAt);
                JdbcUtil.setInstant(statement, 4, session.getExpiresAt());
                JdbcUtil.setInstant(statement, 5, session.getRevokedAt());
                statement.executeUpdate();
                return null;
            } catch (SQLException e) {
                if (JdbcUtil.UNIQUE_VIOLATION.equals(e.getSQLState())) {
                    throw new ConflictException("Active session already exists");
                }
                throw e;
            }
        });
    }

    @Override
    public Optional<AuthSession> findById(UUID sessionId) {
        Objects.requireNonNull(sessionId, "sessionId");
        logger.debug("Finding auth session by ID");
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(FIND_BY_ID_SQL)) {
                statement.setObject(1, sessionId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapSession(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    @Override
    public Optional<AuthSession> findActive(UUID sessionId, long userId) {
        Objects.requireNonNull(sessionId, "sessionId");
        logger.debug("Finding active auth session userId={}", userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_ACTIVE_SQL)) {
                statement.setObject(1, sessionId);
                statement.setLong(2, userId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapSession(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    @Override
    public Optional<AuthSession> findActiveByUserId(long userId) {
        logger.debug("Finding active auth session by user userId={}", userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_ACTIVE_BY_USER_SQL)) {
                statement.setLong(1, userId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapSession(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    @Override
    public int revokeAllActive(long userId, Instant revokedAt) {
        Objects.requireNonNull(revokedAt, "revokedAt");
        logger.debug("Revoking all active sessions userId={}", userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(REVOKE_ALL_ACTIVE_SQL)) {
                JdbcUtil.setInstant(statement, 1, revokedAt);
                statement.setLong(2, userId);
                return statement.executeUpdate();
            }
        });
    }

    @Override
    public boolean revoke(UUID sessionId, long userId, Instant revokedAt) {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(revokedAt, "revokedAt");
        logger.debug("Revoking auth session userId={}", userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(REVOKE_ONE_SQL)) {
                JdbcUtil.setInstant(statement, 1, revokedAt);
                statement.setObject(2, sessionId);
                statement.setLong(3, userId);
                return statement.executeUpdate() == 1;
            }
        });
    }

    @Override
    public int deleteExpired(Instant cutoff) {
        Objects.requireNonNull(cutoff, "cutoff");
        logger.debug("Deleting sessions expired before {}", cutoff);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(DELETE_EXPIRED_SQL)) {
                JdbcUtil.setInstant(statement, 1, cutoff);
                return statement.executeUpdate();
            }
        });
    }

    private static AuthSession mapSession(ResultSet resultSet) throws SQLException {
        AuthSession session = new AuthSession();
        session.setSessionId(resultSet.getObject("session_id", UUID.class));
        session.setUserId(resultSet.getLong("user_id"));
        session.setCreatedAt(JdbcUtil.toInstant(
                resultSet.getObject("created_at", OffsetDateTime.class)));
        session.setExpiresAt(JdbcUtil.toInstant(
                resultSet.getObject("expires_at", OffsetDateTime.class)));
        session.setRevokedAt(JdbcUtil.toInstant(
                resultSet.getObject("revoked_at", OffsetDateTime.class)));
        return session;
    }
}
