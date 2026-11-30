package com.kiwi.server.dao;

import com.kiwi.server.config.Database;
import com.kiwi.server.model.Message;
import com.kiwi.server.model.MessageType;
import com.kiwi.server.util.JdbcUtil;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class MessageDaoImpl implements MessageDao {
    private static final String INSERT_IF_ABSENT_SQL =
            "INSERT INTO messages "
                    + "(conversation_id, sender_id, recipient_id, epoch, ciphertext, "
                    + "iv, msg_type, client_msg_id) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                    + "ON CONFLICT (conversation_id, sender_id, "
                    + "COALESCE(recipient_id, 0), client_msg_id) DO NOTHING "
                    + "RETURNING message_id, created_at";
    private static final String FIND_BY_CLIENT_ID_SQL =
            "SELECT message_id, conversation_id, sender_id, recipient_id, epoch, "
                    + "ciphertext, iv, msg_type, client_msg_id, created_at "
                    + "FROM messages "
                    + "WHERE conversation_id = ? AND sender_id = ? "
                    + "AND COALESCE(recipient_id, 0) = ? AND client_msg_id = ?";
    private static final String FIND_AFTER_SQL =
            "SELECT message_id, conversation_id, sender_id, recipient_id, epoch, "
                    + "ciphertext, iv, msg_type, client_msg_id, created_at "
                    + "FROM messages "
                    + "WHERE conversation_id = ? AND message_id > ? "
                    + "AND (recipient_id IS NULL OR recipient_id = ?) "
                    + "ORDER BY message_id ASC LIMIT ?";
    private static final String FIND_SYNC_AFTER_SQL =
            "SELECT ms.message_id, ms.conversation_id, ms.sender_id, "
                    + "ms.recipient_id, ms.epoch, ms.ciphertext, ms.iv, ms.msg_type, "
                    + "ms.client_msg_id, ms.created_at "
                    + "FROM messages ms "
                    + "JOIN conversation_members m "
                    + "ON m.conversation_id = ms.conversation_id "
                    + "WHERE m.user_id = ? "
                    + "AND ms.message_id > ? "
                    + "AND ms.message_id > m.history_floor_msg_id "
                    + "AND (ms.recipient_id IS NULL OR ms.recipient_id = ?) "
                    + "ORDER BY ms.message_id ASC LIMIT ?";

    private final Database database;

    public MessageDaoImpl(Database database) {
        this.database = database;
    }

    @Override
    public Optional<Message> findByClientMsgId(long conversationId, long senderId,
                                               Long recipientId, String clientMsgId) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(FIND_BY_CLIENT_ID_SQL)) {
                statement.setLong(1, conversationId);
                statement.setLong(2, senderId);
                statement.setLong(3, recipientId == null ? 0L : recipientId);
                statement.setString(4, clientMsgId);
                return findOne(statement);
            }
        });
    }

    @Override
    public Optional<Message> insertIfAbsent(Message message) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(INSERT_IF_ABSENT_SQL)) {
                bindInsert(statement, message);
                return readInserted(statement, message);
            }
        });
    }

    @Override
    public List<Message> findAfter(long conversationId, long viewerUserId,
                                   long afterMessageId, int limit) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(FIND_AFTER_SQL)) {
                statement.setLong(1, conversationId);
                statement.setLong(2, afterMessageId);
                statement.setLong(3, viewerUserId);
                statement.setInt(4, limit);
                return findAll(statement);
            }
        });
    }

    @Override
    public List<Message> findSyncAfter(long userId, long afterMessageId, int limit) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(FIND_SYNC_AFTER_SQL)) {
                statement.setLong(1, userId);
                statement.setLong(2, afterMessageId);
                statement.setLong(3, userId);
                statement.setInt(4, limit);
                return findAll(statement);
            }
        });
    }

    private static void bindInsert(PreparedStatement statement, Message message)
            throws SQLException {
        statement.setLong(1, message.getConversationId());
        statement.setLong(2, message.getSenderId());
        setNullableLong(statement, 3, message.getRecipientId());
        setNullableLong(statement, 4, message.getEpoch());
        statement.setString(5, message.getCiphertext());
        statement.setString(6, message.getIv());
        statement.setString(7, message.getMessageType().name());
        statement.setString(8, message.getClientMsgId());
    }

    private static void setNullableLong(PreparedStatement statement, int index, Long value)
            throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.BIGINT);
            return;
        }
        statement.setLong(index, value);
    }

    private static Optional<Message> readInserted(PreparedStatement statement,
                                                  Message message) throws SQLException {
        try (ResultSet resultSet = statement.executeQuery()) {
            if (!resultSet.next()) {
                return Optional.empty();
            }
            message.setMessageId(resultSet.getLong("message_id"));
            message.setCreatedAt(JdbcUtil.toInstant(
                    resultSet.getObject("created_at", OffsetDateTime.class)));
            return Optional.of(message);
        }
    }

    private static Optional<Message> findOne(PreparedStatement statement)
            throws SQLException {
        try (ResultSet resultSet = statement.executeQuery()) {
            return resultSet.next()
                    ? Optional.of(mapMessage(resultSet))
                    : Optional.empty();
        }
    }

    private static List<Message> findAll(PreparedStatement statement) throws SQLException {
        try (ResultSet resultSet = statement.executeQuery()) {
            List<Message> messages = new ArrayList<>();
            while (resultSet.next()) {
                messages.add(mapMessage(resultSet));
            }
            return messages;
        }
    }

    private static Message mapMessage(ResultSet resultSet) throws SQLException {
        Message message = new Message();
        message.setMessageId(resultSet.getLong("message_id"));
        message.setConversationId(resultSet.getLong("conversation_id"));
        message.setSenderId(resultSet.getLong("sender_id"));
        long recipientId = resultSet.getLong("recipient_id");
        message.setRecipientId(resultSet.wasNull() ? null : recipientId);
        long epoch = resultSet.getLong("epoch");
        message.setEpoch(resultSet.wasNull() ? null : epoch);
        message.setCiphertext(resultSet.getString("ciphertext"));
        message.setIv(resultSet.getString("iv"));
        message.setMessageType(MessageType.valueOf(resultSet.getString("msg_type")));
        message.setClientMsgId(resultSet.getString("client_msg_id"));
        message.setCreatedAt(JdbcUtil.toInstant(
                resultSet.getObject("created_at", OffsetDateTime.class)));
        return message;
    }
}
