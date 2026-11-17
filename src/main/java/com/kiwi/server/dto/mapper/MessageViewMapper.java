package com.kiwi.server.dto.mapper;

import com.kiwi.server.model.MessageType;
import com.kiwi.server.dto.response.MessagePageResponse;
import com.kiwi.server.dto.response.MessageResponse;
import com.kiwi.server.dto.response.SendMessageResponse;
import com.kiwi.server.model.Message;
import com.kiwi.server.model.MessagePage;
import com.kiwi.server.model.SendResult;

import java.util.ArrayList;
import java.util.List;

/**
 * Message-to-DTO mapping. Ciphertext and IV are copied verbatim.
 */
public final class MessageViewMapper {
    private MessageViewMapper() {
    }

    public static MessageResponse toResponse(Message message) {
        return new MessageResponse(message.getMessageId(), message.getMessageId(),
                message.getConversationId(), message.getSenderId(),
                typeName(message), message.getRecipientId(), message.getEpoch(),
                message.getCiphertext(), message.getIv(), message.getClientMsgId(),
                message.getCreatedAt());
    }

    public static SendMessageResponse toSendResponse(SendResult result) {
        Message message = result.getMessage();
        return new SendMessageResponse(message.getMessageId(), message.getClientMsgId(),
                message.getCreatedAt(), result.isDuplicate());
    }

    public static MessagePageResponse toPageResponse(MessagePage page) {
        List<MessageResponse> messages = new ArrayList<>(page.getMessages().size());
        for (Message message : page.getMessages()) {
            messages.add(toResponse(message));
        }
        return new MessagePageResponse(messages, page.getNextCursor(), page.hasMore());
    }

    /** The wire text of the message kind; a message without a kind (not possible from the database) maps to null. */
    private static String typeName(Message message) {
        return message.getMessageType() == null ? null : message.getMessageType().name();
    }
}
