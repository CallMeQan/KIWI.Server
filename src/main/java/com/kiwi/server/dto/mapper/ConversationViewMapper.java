package com.kiwi.server.dto.mapper;

import com.kiwi.server.dto.response.ConversationResponse;
import com.kiwi.server.model.Conversation;
import com.kiwi.server.model.ConversationDetails;

import java.util.List;

/**
 * Entity-to-DTO mapping. Metadata and member IDs are copied verbatim.
 */
public final class ConversationViewMapper {
    private ConversationViewMapper() {
    }

    public static ConversationResponse toResponse(ConversationDetails details) {
        Conversation conversation = 
                details.getConversation();
        return new ConversationResponse(conversation.getConversationId(),
                conversation.getType(), conversation.getEncryptedMeta(),
                conversation.getCreatedAt(), List.copyOf(details.getMemberIds()),
                details.getMyRole().name(), conversation.getEpoch(),
                conversation.getLastMsgId());
    }
}
