package com.kiwi.server.dao;

import com.kiwi.server.config.Database;
import com.kiwi.server.util.JdbcUtil;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;

public final class DeliveryTokenDaoImpl implements DeliveryTokenDao {
    private static final String INSERT_SQL =
            "INSERT INTO delivery_tokens (token_hash, issued_at, expires_at) "
                    + "VALUES (?, ?, ?)";
    private static final String CONSUME_SQL =
            "UPDATE delivery_tokens SET used_at = now() "
                    + "WHERE token_hash = ? AND used_at IS NULL "
                    + "AND expires_at > now() "
                    + "RETURNING token_hash";
    private static final String DELETE_EXPIRED_SQL =
            "DELETE FROM delivery_tokens WHERE expires_at < ?";

    private final Database database;

    public DeliveryTokenDaoImpl(Database database) {
        this.database = database;
    }

    @Override
    public void insert(String tokenHash, Instant issuedAt, Instant expiresAt) {
        database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(INSERT_SQL)) {
                statement.setString(1, tokenHash);
                JdbcUtil.setInstant(statement, 2, issuedAt);
                JdbcUtil.setInstant(statement, 3, expiresAt);
                statement.executeUpdate();
                return null;
            }
        });
    }

    @Override
    public boolean consume(String tokenHash) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(CONSUME_SQL)) {
                statement.setString(1, tokenHash);
                return hasRow(statement);
            }
        });
    }

    @Override
    public int deleteExpired(Instant cutoff) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(DELETE_EXPIRED_SQL)) {
                JdbcUtil.setInstant(statement, 1, cutoff);
                return statement.executeUpdate();
            }
        });
    }

    private static boolean hasRow(PreparedStatement statement) throws SQLException {
        try (ResultSet resultSet = statement.executeQuery()) {
            return resultSet.next();
        }
    }
}
