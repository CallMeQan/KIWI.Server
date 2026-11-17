package com.kiwi.server.dao;

import com.kiwi.server.model.MemberRole;
import com.kiwi.server.config.Database;
import com.kiwi.server.model.Conversation;
import com.kiwi.server.model.ConversationMember;
import com.kiwi.server.model.DirectConversation;
import com.kiwi.server.model.GroupConversation;
import com.kiwi.server.util.JdbcUtil;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ConversationDaoImpl implements ConversationDao {
    private static final Logger logger = LoggerFactory.getLogger(ConversationDaoImpl.class);

    private static final String INSERT_DIRECT_SQL =
            "INSERT INTO conversations (type, direct_user_low, direct_user_high) "
                    + "VALUES ('DIRECT', ?, ?) "
                    + "RETURNING conversation_id, last_msg_id, epoch, created_at";
    private static final String INSERT_GROUP_SQL =
            "INSERT INTO conversations (type, encrypted_meta) "
                    + "VALUES ('GROUP', ?) "
                    + "RETURNING conversation_id, encrypted_meta, last_msg_id, epoch, created_at";
    private static final String FIND_BY_ID_SQL =
            "SELECT conversation_id, type, encrypted_meta, direct_user_low, "
                    + "direct_user_high, last_msg_id, epoch, created_at "
                    + "FROM conversations WHERE conversation_id = ?";
    private static final String FIND_BY_USER_SQL =
            "SELECT c.conversation_id, c.type, c.encrypted_meta, c.direct_user_low, "
                    + "c.direct_user_high, c.last_msg_id, c.epoch, c.created_at "
                    + "FROM conversations c "
                    + "JOIN conversation_members m ON m.conversation_id = c.conversation_id "
                    + "WHERE m.user_id = ? "
                    + "ORDER BY c.last_msg_id DESC, c.created_at DESC";
    private static final String FIND_DIRECT_BY_PAIR_SQL =
            "SELECT conversation_id, type, encrypted_meta, direct_user_low, "
                    + "direct_user_high, last_msg_id, epoch, created_at "
                    + "FROM conversations "
                    + "WHERE type = 'DIRECT' AND direct_user_low = ? AND direct_user_high = ?";
    private static final String LOCK_CONVERSATION_SQL =
            "SELECT 1 FROM conversations WHERE conversation_id = ? FOR UPDATE";
    private static final String ADD_MEMBER_SQL =
            "INSERT INTO conversation_members "
                    + "(conversation_id, user_id, role, history_floor_msg_id) "
                    + "VALUES (?, ?, ?, ?) "
                    + "ON CONFLICT (conversation_id, user_id) DO NOTHING";
    private static final String REMOVE_MEMBER_SQL =
            "DELETE FROM conversation_members "
                    + "WHERE conversation_id = ? AND user_id = ?";
    private static final String IS_MEMBER_SQL =
            "SELECT 1 FROM conversation_members "
                    + "WHERE conversation_id = ? AND user_id = ? LIMIT 1";
    private static final String FIND_MEMBER_SQL =
            "SELECT conversation_id, user_id, role, joined_at, "
                    + "history_floor_msg_id, last_read_at "
                    + "FROM conversation_members "
                    + "WHERE conversation_id = ? AND user_id = ?";
    private static final String FIND_MEMBER_IDS_SQL =
            "SELECT user_id FROM conversation_members "
                    + "WHERE conversation_id = ? ORDER BY user_id";
    private static final String FIND_PUSH_MEMBER_IDS_SQL =
            "SELECT user_id FROM conversation_members "
                    + "WHERE conversation_id = ? AND history_floor_msg_id < ? "
                    + "ORDER BY user_id";
    private static final String FIND_MEMBERS_SQL =
            "SELECT conversation_id, user_id, role, joined_at, "
                    + "history_floor_msg_id, last_read_at "
                    + "FROM conversation_members "
                    + "WHERE conversation_id = ? ORDER BY user_id";
    private static final String UPDATE_META_SQL =
            "UPDATE conversations SET encrypted_meta = ? WHERE conversation_id = ?";
    private static final String ADVANCE_LAST_MSG_SQL =
            "UPDATE conversations SET last_msg_id = GREATEST(last_msg_id, ?) "
                    + "WHERE conversation_id = ?";
    private static final String DELETE_SQL =
            "DELETE FROM conversations WHERE conversation_id = ?";
    private static final String BUMP_EPOCH_SQL =
            "UPDATE conversations SET epoch = epoch + 1 "
                    + "WHERE conversation_id = ? RETURNING epoch";

    private final Database database;

    public ConversationDaoImpl(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public DirectConversation insertDirect(long lowUserId, long highUserId) {
        logger.debug("Inserting direct conversation");
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(INSERT_DIRECT_SQL)) {
                statement.setLong(1, lowUserId);
                statement.setLong(2, highUserId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        throw new SQLException(
                                "Direct conversation insert did not return a row");
                    }
                    DirectConversation conversation = new DirectConversation();
                    conversation.setConversationId(resultSet.getLong("conversation_id"));
                    conversation.setDirectUserLow(lowUserId);
                    conversation.setDirectUserHigh(highUserId);
                    conversation.setLastMsgId(resultSet.getLong("last_msg_id"));
                    conversation.setEpoch(resultSet.getLong("epoch"));
                    conversation.setCreatedAt(JdbcUtil.toInstant(
                            resultSet.getObject("created_at", OffsetDateTime.class)));
                    logger.debug("Inserted direct conversation conversationId={}",
                            conversation.getConversationId());
                    return conversation;
                }
            }
        });
    }

    @Override
    public GroupConversation insertGroup(String encryptedMeta) {
        logger.debug("Inserting group conversation");
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(INSERT_GROUP_SQL)) {
                statement.setString(1, encryptedMeta);
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        throw new SQLException(
                                "Group conversation insert did not return a row");
                    }
                    GroupConversation conversation = new GroupConversation();
                    conversation.setConversationId(resultSet.getLong("conversation_id"));
                    conversation.setEncryptedMeta(resultSet.getString("encrypted_meta"));
                    conversation.setLastMsgId(resultSet.getLong("last_msg_id"));
                    conversation.setEpoch(resultSet.getLong("epoch"));
                    conversation.setCreatedAt(JdbcUtil.toInstant(
                            resultSet.getObject("created_at", OffsetDateTime.class)));
                    logger.debug("Inserted group conversation conversationId={}",
                            conversation.getConversationId());
                    return conversation;
                }
            }
        });
    }

    @Override
    public Optional<Conversation> findById(long conversationId) {
        logger.debug("Finding conversation conversationId={}", conversationId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_BY_ID_SQL)) {
                statement.setLong(1, conversationId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapConversation(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    @Override
    public List<Conversation> findByUserId(long userId) {
        logger.debug("Finding conversations for userId={}", userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_BY_USER_SQL)) {
                statement.setLong(1, userId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    List<Conversation> conversations = new ArrayList<>();
                    while (resultSet.next()) {
                        conversations.add(mapConversation(resultSet));
                    }
                    return conversations;
                }
            }
        });
    }

    @Override
    public Optional<Conversation> findDirectByPair(long lowUserId, long highUserId) {
        logger.debug("Finding direct conversation by pair");
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_DIRECT_BY_PAIR_SQL)) {
                statement.setLong(1, lowUserId);
                statement.setLong(2, highUserId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapConversation(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    @Override
    public boolean lockConversation(long conversationId) {
        logger.debug("Locking conversation conversationId={}", conversationId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(LOCK_CONVERSATION_SQL)) {
                statement.setLong(1, conversationId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next();
                }
            }
        });
    }

    @Override
    public boolean addMember(long conversationId, long userId, MemberRole role,
                             long historyFloorMsgId) {
        logger.debug("Adding conversation member conversationId={} userId={}",
                conversationId, userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(ADD_MEMBER_SQL)) {
                statement.setLong(1, conversationId);
                statement.setLong(2, userId);
                statement.setString(3, role.name());
                statement.setLong(4, historyFloorMsgId);
                return statement.executeUpdate() == 1;
            }
        });
    }

    @Override
    public long bumpEpoch(long conversationId) {
        logger.debug("Bumping conversation epoch conversationId={}", conversationId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(BUMP_EPOCH_SQL)) {
                statement.setLong(1, conversationId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        throw new SQLException("Epoch bump did not return a row");
                    }
                    return resultSet.getLong("epoch");
                }
            }
        });
    }

    @Override
    public boolean removeMember(long conversationId, long userId) {
        logger.debug("Removing conversation member conversationId={} userId={}",
                conversationId, userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(REMOVE_MEMBER_SQL)) {
                statement.setLong(1, conversationId);
                statement.setLong(2, userId);
                return statement.executeUpdate() == 1;
            }
        });
    }

    @Override
    public boolean isMember(long conversationId, long userId) {
        logger.debug("Checking conversation membership conversationId={} userId={}",
                conversationId, userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(IS_MEMBER_SQL)) {
                statement.setLong(1, conversationId);
                statement.setLong(2, userId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next();
                }
            }
        });
    }

    @Override
    public Optional<ConversationMember> findMember(long conversationId, long userId) {
        logger.debug("Finding conversation member conversationId={} userId={}",
                conversationId, userId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_MEMBER_SQL)) {
                statement.setLong(1, conversationId);
                statement.setLong(2, userId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapMember(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    @Override
    public List<Long> findMemberIds(long conversationId) {
        logger.debug("Finding conversation member IDs conversationId={}", conversationId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_MEMBER_IDS_SQL)) {
                statement.setLong(1, conversationId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    List<Long> memberIds = new ArrayList<>();
                    while (resultSet.next()) {
                        memberIds.add(resultSet.getLong("user_id"));
                    }
                    return memberIds;
                }
            }
        });
    }

    @Override
    public List<Long> findMemberIdsWithHistoryFloorBelow(long conversationId,
                                                         long messageId) {
        logger.debug("Finding push members conversationId={} messageId={}",
                conversationId, messageId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_PUSH_MEMBER_IDS_SQL)) {
                statement.setLong(1, conversationId);
                statement.setLong(2, messageId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    List<Long> memberIds = new ArrayList<>();
                    while (resultSet.next()) {
                        memberIds.add(resultSet.getLong("user_id"));
                    }
                    return memberIds;
                }
            }
        });
    }

    @Override
    public List<ConversationMember> findMembers(long conversationId) {
        logger.debug("Finding conversation members conversationId={}", conversationId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_MEMBERS_SQL)) {
                statement.setLong(1, conversationId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    List<ConversationMember> members = new ArrayList<>();
                    while (resultSet.next()) {
                        members.add(mapMember(resultSet));
                    }
                    return members;
                }
            }
        });
    }

    @Override
    public boolean updateEncryptedMeta(long conversationId, String encryptedMeta) {
        logger.debug("Updating conversation metadata conversationId={}", conversationId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(UPDATE_META_SQL)) {
                statement.setString(1, encryptedMeta);
                statement.setLong(2, conversationId);
                return statement.executeUpdate() == 1;
            }
        });
    }

    @Override
    public boolean advanceLastMsgId(long conversationId, long messageId) {
        logger.debug("Advancing conversation last message conversationId={} messageId={}",
                conversationId, messageId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(ADVANCE_LAST_MSG_SQL)) {
                statement.setLong(1, messageId);
                statement.setLong(2, conversationId);
                return statement.executeUpdate() == 1;
            }
        });
    }

    @Override
    public boolean deleteById(long conversationId) {
        logger.debug("Deleting conversation conversationId={}", conversationId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(DELETE_SQL)) {
                statement.setLong(1, conversationId);
                return statement.executeUpdate() == 1;
            }
        });
    }

    private static Conversation mapConversation(ResultSet resultSet) throws SQLException {
        String type = resultSet.getString("type");
        Conversation conversation;
        if (DirectConversation.TYPE.equals(type)) {
            DirectConversation direct = new DirectConversation();
            direct.setDirectUserLow(resultSet.getLong("direct_user_low"));
            direct.setDirectUserHigh(resultSet.getLong("direct_user_high"));
            conversation = direct;
        } else if (GroupConversation.TYPE.equals(type)) {
            conversation = new GroupConversation();
        } else {
            throw new SQLException("Unknown conversation type: " + type);
        }

        conversation.setConversationId(resultSet.getLong("conversation_id"));
        conversation.setEncryptedMeta(resultSet.getString("encrypted_meta"));
        conversation.setLastMsgId(resultSet.getLong("last_msg_id"));
        conversation.setEpoch(resultSet.getLong("epoch"));
        conversation.setCreatedAt(JdbcUtil.toInstant(
                resultSet.getObject("created_at", OffsetDateTime.class)));
        return conversation;
    }

    private static ConversationMember mapMember(ResultSet resultSet) throws SQLException {
        ConversationMember member = new ConversationMember();
        member.setConversationId(resultSet.getLong("conversation_id"));
        member.setUserId(resultSet.getLong("user_id"));
        member.setRole(MemberRole.valueOf(resultSet.getString("role")));
        member.setJoinedAt(JdbcUtil.toInstant(
                resultSet.getObject("joined_at", OffsetDateTime.class)));
        member.setHistoryFloorMsgId(resultSet.getLong("history_floor_msg_id"));
        member.setLastReadAt(JdbcUtil.toInstant(
                resultSet.getObject("last_read_at", OffsetDateTime.class)));
        return member;
    }
}
