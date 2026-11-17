package com.kiwi.server.dto.mapper;

import com.kiwi.server.model.MemberRole;
import com.kiwi.server.dto.response.ConversationResponse;
import com.kiwi.server.model.ConversationDetails;
import com.kiwi.server.model.ConversationMember;
import com.kiwi.server.model.DirectConversation;
import com.kiwi.server.model.GroupConversation;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ConversationViewMapperTest {
    @Test
    void mapsDirectConversationWithOpaqueFields() {
        DirectConversation conversation = new DirectConversation();
        conversation.setConversationId(7L);
        conversation.setDirectUserLow(2L);
        conversation.setDirectUserHigh(5L);
        conversation.setLastMsgId(12L);
        conversation.setCreatedAt(Instant.parse("2026-10-28T12:00:00Z"));

        ConversationResponse response = ConversationViewMapper.toResponse(
                new ConversationDetails(conversation, List.of(2L, 5L),
                        MemberRole.MEMBER));

        assertEquals(7L, response.getConversationId());
        assertEquals(DirectConversation.TYPE, response.getType());
        assertNull(response.getEncryptedMeta());
        assertEquals(List.of(2L, 5L), response.getMemberIds());
        assertEquals(MemberRole.MEMBER.name(), response.getMyRole());
        assertEquals(12L, response.getLastMsgId());
        assertEquals(Instant.parse("2026-10-28T12:00:00Z"), response.getCreatedAt());
    }

    @Test
    void mapsGroupMetadataVerbatim() {
        String meta = "  encrypted\nmeta  ";
        GroupConversation conversation = new GroupConversation();
        conversation.setConversationId(9L);
        conversation.setEncryptedMeta(meta);

        ConversationResponse response = ConversationViewMapper.toResponse(
                new ConversationDetails(conversation, List.of(1L),
                        MemberRole.OWNER));

        assertEquals(GroupConversation.TYPE, response.getType());
        assertEquals(meta, response.getEncryptedMeta());
        assertEquals(MemberRole.OWNER.name(), response.getMyRole());
    }
}
