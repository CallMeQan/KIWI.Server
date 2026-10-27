package com.kiwi.server.dao;

import com.kiwi.server.config.Database;
import com.kiwi.server.model.Profile;
import com.kiwi.server.util.JdbcUtil;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Logger;

public final class ProfileDaoImpl implements ProfileDao {
    private static final Logger logger = Logger.getLogger(ProfileDaoImpl.class.getName());
    private static final String INSERT_EMPTY_SQL =
            "INSERT INTO profiles (user_id) VALUES (?)";
    private static final String FIND_BY_USER_ID_SQL =
            "SELECT user_id, display_name, avatar_blob_id, updated_at "
                    + "FROM profiles WHERE user_id = ?";

    private final Database database;

    public ProfileDaoImpl(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public void insertEmpty(long userId) {
        logger.fine(() -> "Inserting empty profile userId=" + userId);
        database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(INSERT_EMPTY_SQL)) {
                statement.setLong(1, userId);
                statement.executeUpdate();
                return null;
            }
        });
    }

    @Override
    public Optional<Profile> findByUserId(long userId) {
        logger.fine(() -> "Finding profile userId=" + userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_BY_USER_ID_SQL)) {
                statement.setLong(1, userId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        return Optional.empty();
                    }
                    Profile profile = new Profile();
                    profile.setUserId(resultSet.getLong("user_id"));
                    profile.setDisplayName(resultSet.getString("display_name"));

                    long avatarBlobId = resultSet.getLong("avatar_blob_id");
                    profile.setAvatarBlobId(resultSet.wasNull() ? null : avatarBlobId);
                    profile.setUpdatedAt(JdbcUtil.toInstant(
                            resultSet.getObject("updated_at", OffsetDateTime.class)));
                    return Optional.of(profile);
                }
            }
        });
    }
}
