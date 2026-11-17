package com.kiwi.server.view;

import com.kiwi.server.dto.ConversationResponse;
import com.kiwi.server.model.Conversation;
import com.kiwi.server.model.ConversationDetails;

import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Entity-to-DTO mapping. Metadata and member IDs are copied verbatim.
 */
public final class ConversationViewMapper {
    private static final Logger logger = LoggerFactory.getLogger(ConversationViewMapper.class);

    private ConversationViewMapper() {
    }

    public static ConversationResponse toResponse(ConversationDetails details) {
        Objects.requireNonNull(details, "details");
        Conversation conversation = Objects.requireNonNull(
                details.getConversation(), "conversation");
        logger.debug("Mapping conversation response conversationId={}",
                conversation.getConversationId());
        return new ConversationResponse(conversation.getConversationId(),
                conversation.getType(), conversation.getEncryptedMeta(),
                conversation.getCreatedAt(), List.copyOf(details.getMemberIds()),
                details.getMyRole().name(), conversation.getEpoch(),
                conversation.getLastMsgId());
    }
}
