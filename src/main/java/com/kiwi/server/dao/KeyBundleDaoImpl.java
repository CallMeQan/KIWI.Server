package com.kiwi.server.dao;

import com.kiwi.server.config.Database;
import com.kiwi.server.model.KeyBundle;
import com.kiwi.server.util.JdbcUtil;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class KeyBundleDaoImpl implements KeyBundleDao {
    private static final Logger logger = LoggerFactory.getLogger(KeyBundleDaoImpl.class);
    private static final String UPSERT_SQL =
            "INSERT INTO key_bundles "
                    + "(user_id, identity_key, signed_pre_key, pre_key_signature) "
                    + "VALUES (?, ?, ?, ?) "
                    + "ON CONFLICT (user_id) DO UPDATE "
                    + "SET identity_key = EXCLUDED.identity_key, "
                    + "signed_pre_key = EXCLUDED.signed_pre_key, "
                    + "pre_key_signature = EXCLUDED.pre_key_signature, "
                    + "updated_at = now() "
                    + "RETURNING user_id, identity_key, signed_pre_key, "
                    + "pre_key_signature, updated_at";
    private static final String FIND_BY_USER_ID_SQL =
            "SELECT kb.user_id, kb.identity_key, kb.signed_pre_key, "
                    + "kb.pre_key_signature, kb.updated_at "
                    + "FROM key_bundles kb "
                    + "JOIN users u ON u.id = kb.user_id "
                    + "WHERE kb.user_id = ? AND u.deleted_at IS NULL";

    private final Database database;

    public KeyBundleDaoImpl(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public KeyBundle upsert(KeyBundle bundle) {
        Objects.requireNonNull(bundle, "bundle");
        logger.debug("Upserting key bundle userId={}", bundle.getUserId());
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(UPSERT_SQL)) {
                statement.setLong(1, bundle.getUserId());
                statement.setString(2, bundle.getIdentityKey());
                statement.setString(3, bundle.getSignedPreKey());
                statement.setString(4, bundle.getPreKeySignature());
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        throw new SQLException("Key bundle upsert did not return a row");
                    }
                    return mapBundle(resultSet);
                }
            }
        });
    }

    @Override
    public Optional<KeyBundle> findByUserId(long userId) {
        logger.debug("Finding key bundle userId={}", userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_BY_USER_ID_SQL)) {
                statement.setLong(1, userId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapBundle(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    private static KeyBundle mapBundle(ResultSet resultSet) throws SQLException {
        KeyBundle bundle = new KeyBundle();
        bundle.setUserId(resultSet.getLong("user_id"));
        bundle.setIdentityKey(resultSet.getString("identity_key"));
        bundle.setSignedPreKey(resultSet.getString("signed_pre_key"));
        bundle.setPreKeySignature(resultSet.getString("pre_key_signature"));
        bundle.setUpdatedAt(JdbcUtil.toInstant(
                resultSet.getObject("updated_at", OffsetDateTime.class)));
        return bundle;
    }
}
