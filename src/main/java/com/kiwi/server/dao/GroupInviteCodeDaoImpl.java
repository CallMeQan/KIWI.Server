package com.kiwi.server.dao;

import com.kiwi.server.config.Database;
import com.kiwi.server.model.GroupInviteCode;
import com.kiwi.server.util.JdbcUtil;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GroupInviteCodeDaoImpl implements GroupInviteCodeDao {
    private static final Logger logger = LoggerFactory.getLogger(GroupInviteCodeDaoImpl.class);

    private static final String INSERT_SQL =
            "INSERT INTO group_invite_codes "
                    + "(conversation_id, code_hash, created_by, expires_at) "
                    + "VALUES (?, ?, ?, ?) "
                    + "RETURNING invite_id, created_at, expires_at, revoked_at";
    private static final String FIND_BY_HASH_SQL =
            "SELECT invite_id, conversation_id, code_hash, created_by, "
                    + "created_at, expires_at, revoked_at "
                    + "FROM group_invite_codes WHERE code_hash = ?";
    private static final String FIND_ACTIVE_BY_HASH_SQL =
            "SELECT invite_id, conversation_id, code_hash, created_by, "
                    + "created_at, expires_at, revoked_at "
                    + "FROM group_invite_codes "
                    + "WHERE code_hash = ? AND revoked_at IS NULL AND expires_at > now()";
    private static final String REVOKE_ACTIVE_SQL =
            "UPDATE group_invite_codes SET revoked_at = clock_timestamp() "
                    + "WHERE conversation_id = ? AND revoked_at IS NULL";

    private final Database database;

    public GroupInviteCodeDaoImpl(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public GroupInviteCode insert(long conversationId, String codeHash, long createdBy,
                                  Instant expiresAt) {
        Objects.requireNonNull(codeHash, "codeHash");
        Objects.requireNonNull(expiresAt, "expiresAt");
        logger.debug("Inserting group invite conversationId={}", conversationId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(INSERT_SQL)) {
                statement.setLong(1, conversationId);
                statement.setString(2, codeHash);
                statement.setLong(3, createdBy);
                JdbcUtil.setInstant(statement, 4, expiresAt);
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        throw new SQLException("Invite insert did not return a row");
                    }
                    GroupInviteCode invite = new GroupInviteCode();
                    invite.setInviteId(resultSet.getLong("invite_id"));
                    invite.setConversationId(conversationId);
                    invite.setCodeHash(codeHash);
                    invite.setCreatedBy(createdBy);
                    invite.setCreatedAt(JdbcUtil.toInstant(
                            resultSet.getObject("created_at", OffsetDateTime.class)));
                    invite.setExpiresAt(JdbcUtil.toInstant(
                            resultSet.getObject("expires_at", OffsetDateTime.class)));
                    invite.setRevokedAt(JdbcUtil.toInstant(
                            resultSet.getObject("revoked_at", OffsetDateTime.class)));
                    logger.debug("Inserted group invite inviteId={}",
                            invite.getInviteId());
                    return invite;
                }
            }
        });
    }

    @Override
    public Optional<GroupInviteCode> findByHash(String codeHash) {
        Objects.requireNonNull(codeHash, "codeHash");
        logger.debug("Finding invite by hash");
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_BY_HASH_SQL)) {
                statement.setString(1, codeHash);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapInvite(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    @Override
    public Optional<GroupInviteCode> findActiveByHash(String codeHash) {
        Objects.requireNonNull(codeHash, "codeHash");
        logger.debug("Finding active invite by hash");
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_ACTIVE_BY_HASH_SQL)) {
                statement.setString(1, codeHash);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapInvite(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    @Override
    public boolean revokeActiveByConversation(long conversationId) {
        logger.debug("Revoking active invite conversationId={}", conversationId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(REVOKE_ACTIVE_SQL)) {
                statement.setLong(1, conversationId);
                return statement.executeUpdate() > 0;
            }
        });
    }

    private static GroupInviteCode mapInvite(ResultSet resultSet) throws SQLException {
        GroupInviteCode invite = new GroupInviteCode();
        invite.setInviteId(resultSet.getLong("invite_id"));
        invite.setConversationId(resultSet.getLong("conversation_id"));
        invite.setCodeHash(resultSet.getString("code_hash"));
        invite.setCreatedBy(resultSet.getLong("created_by"));
        invite.setCreatedAt(JdbcUtil.toInstant(
                resultSet.getObject("created_at", OffsetDateTime.class)));
        invite.setExpiresAt(JdbcUtil.toInstant(
                resultSet.getObject("expires_at", OffsetDateTime.class)));
        invite.setRevokedAt(JdbcUtil.toInstant(
                resultSet.getObject("revoked_at", OffsetDateTime.class)));
        return invite;
    }
}
