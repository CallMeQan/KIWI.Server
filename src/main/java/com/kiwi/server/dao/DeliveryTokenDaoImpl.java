package com.kiwi.server.dao;

import com.kiwi.server.config.Database;
import com.kiwi.server.util.JdbcUtil;

import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class DeliveryTokenDaoImpl implements DeliveryTokenDao {
    private static final Logger logger = LoggerFactory.getLogger(DeliveryTokenDaoImpl.class);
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
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public void insert(String tokenHash, Instant issuedAt, Instant expiresAt) {
        Objects.requireNonNull(tokenHash, "tokenHash");
        Objects.requireNonNull(issuedAt, "issuedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        logger.debug("Inserting delivery token expiresAt={}", expiresAt);
        database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(INSERT_SQL)) {
                statement.setString(1, tokenHash);
                JdbcUtil.setInstant(statement, 2, issuedAt);
                JdbcUtil.setInstant(statement, 3, expiresAt);
                statement.executeUpdate();
            }
            return null;
        });
    }

    @Override
    public boolean consume(String tokenHash) {
        Objects.requireNonNull(tokenHash, "tokenHash");
        logger.debug("Consuming delivery token");
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(CONSUME_SQL)) {
                statement.setString(1, tokenHash);
                try (var resultSet = statement.executeQuery()) {
                    return resultSet.next();
                }
            }
        });
    }

    @Override
    public int deleteExpired(Instant cutoff) {
        Objects.requireNonNull(cutoff, "cutoff");
        logger.debug("Deleting expired delivery tokens before={}", cutoff);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(DELETE_EXPIRED_SQL)) {
                JdbcUtil.setInstant(statement, 1, cutoff);
                return statement.executeUpdate();
            }
        });
    }
}
