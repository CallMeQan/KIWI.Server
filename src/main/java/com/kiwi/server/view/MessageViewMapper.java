package com.kiwi.server.view;

import com.kiwi.server.model.MessageType;
import com.kiwi.server.dto.MessagePageResponse;
import com.kiwi.server.dto.MessageResponse;
import com.kiwi.server.dto.SendMessageResponse;
import com.kiwi.server.model.Message;
import com.kiwi.server.model.MessagePage;
import com.kiwi.server.model.SendResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Message-to-DTO mapping. Ciphertext and IV are copied verbatim.
 */
public final class MessageViewMapper {
    private MessageViewMapper() {
    }

    public static MessageResponse toResponse(Message message) {
        Objects.requireNonNull(message, "message");
        return new MessageResponse(message.getMessageId(), message.getMessageId(),
                message.getConversationId(), message.getSenderId(),
                typeName(message), message.getRecipientId(), message.getEpoch(),
                message.getCiphertext(), message.getIv(), message.getClientMsgId(),
                message.getCreatedAt());
    }

    public static SendMessageResponse toSendResponse(SendResult result) {
        Objects.requireNonNull(result, "result");
        Message message = Objects.requireNonNull(result.message(), "message");
        return new SendMessageResponse(message.getMessageId(), message.getClientMsgId(),
                message.getCreatedAt(), result.duplicate());
    }

    public static MessagePageResponse toPageResponse(MessagePage page) {
        Objects.requireNonNull(page, "page");
        List<MessageResponse> messages = new ArrayList<>(page.messages().size());
        for (Message message : page.messages()) {
            messages.add(toResponse(message));
        }
        return new MessagePageResponse(messages, page.nextCursor(), page.hasMore());
    }

    /** The wire text of the message kind; a message without a kind (not possible from the database) maps to null. */
    private static String typeName(Message message) {
        return message.getMessageType() == null ? null : message.getMessageType().name();
    }
}
