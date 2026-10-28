package com.kiwi.server.dao;

import com.kiwi.server.config.Database;
import com.kiwi.server.model.Message;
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

public final class MessageDaoImpl implements MessageDao {
    private static final Logger logger = LoggerFactory.getLogger(MessageDaoImpl.class);

    private static final String INSERT_IF_ABSENT_SQL =
            "INSERT INTO messages "
                    + "(conversation_id, ciphertext, iv, msg_type, client_msg_id) "
                    + "VALUES (?, ?, ?, ?, ?) "
                    + "ON CONFLICT (conversation_id, client_msg_id) DO NOTHING "
                    + "RETURNING message_id, created_at";
    private static final String FIND_BY_CLIENT_ID_SQL =
            "SELECT message_id, conversation_id, ciphertext, iv, msg_type, "
                    + "client_msg_id, created_at FROM messages "
                    + "WHERE conversation_id = ? AND client_msg_id = ?";
    private static final String FIND_AFTER_SQL =
            "SELECT message_id, conversation_id, ciphertext, iv, msg_type, "
                    + "client_msg_id, created_at FROM messages "
                    + "WHERE conversation_id = ? AND message_id > ? "
                    + "ORDER BY message_id ASC LIMIT ?";
    private static final String ADVANCE_CURSOR_SQL =
            "UPDATE conversation_members "
                    + "SET last_delivered_msg_id = GREATEST(last_delivered_msg_id, ?) "
                    + "WHERE conversation_id = ? AND user_id = ?";

    private final Database database;

    public MessageDaoImpl(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public Optional<Message> findByClientMsgId(long conversationId, String clientMsgId) {
        logger.debug("Finding message by client ID conversationId={}", conversationId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_BY_CLIENT_ID_SQL)) {
                statement.setLong(1, conversationId);
                statement.setString(2, clientMsgId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next()
                            ? Optional.of(mapMessage(resultSet))
                            : Optional.empty();
                }
            }
        });
    }

    @Override
    public Optional<Message> insertIfAbsent(Message message) {
        logger.debug("Inserting message conversationId={}", message.getConversationId());
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(INSERT_IF_ABSENT_SQL)) {
                statement.setLong(1, message.getConversationId());
                statement.setString(2, message.getCiphertext());
                statement.setString(3, message.getIv());
                statement.setString(4, message.getMessageType());
                statement.setString(5, message.getClientMsgId());
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        return Optional.empty();
                    }
                    message.setMessageId(resultSet.getLong("message_id"));
                    message.setCreatedAt(JdbcUtil.toInstant(
                            resultSet.getObject("created_at", OffsetDateTime.class)));
                    logger.debug("Inserted message messageId={} conversationId={}",
                            message.getMessageId(), message.getConversationId());
                    return Optional.of(message);
                }
            }
        });
    }

    @Override
    public List<Message> findAfter(long conversationId, long afterMessageId, int limit) {
        logger.debug("Finding messages conversationId={} after={} limit={}",
                conversationId, afterMessageId, limit);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(FIND_AFTER_SQL)) {
                statement.setLong(1, conversationId);
                statement.setLong(2, afterMessageId);
                statement.setInt(3, limit);
                try (ResultSet resultSet = statement.executeQuery()) {
                    List<Message> messages = new ArrayList<>();
                    while (resultSet.next()) {
                        messages.add(mapMessage(resultSet));
                    }
                    return messages;
                }
            }
        });
    }

    @Override
    public boolean advanceCursor(long conversationId, long userId, long messageId) {
        logger.debug("Advancing member cursor conversationId={} userId={} messageId={}",
                conversationId, userId, messageId);
        return database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(ADVANCE_CURSOR_SQL)) {
                statement.setLong(1, messageId);
                statement.setLong(2, conversationId);
                statement.setLong(3, userId);
                return statement.executeUpdate() == 1;
            }
        });
    }

    private static Message mapMessage(ResultSet resultSet) throws SQLException {
        Message message = new Message();
        message.setMessageId(resultSet.getLong("message_id"));
        message.setConversationId(resultSet.getLong("conversation_id"));
        message.setCiphertext(resultSet.getString("ciphertext"));
        message.setIv(resultSet.getString("iv"));
        message.setMessageType(resultSet.getString("msg_type"));
        message.setClientMsgId(resultSet.getString("client_msg_id"));
        message.setCreatedAt(JdbcUtil.toInstant(
                resultSet.getObject("created_at", OffsetDateTime.class)));
        return message;
    }
}
