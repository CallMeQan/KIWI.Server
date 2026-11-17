package com.kiwi.server.dto.mapper;

import com.kiwi.server.model.MessageType;
import com.kiwi.server.dto.response.MessagePageResponse;
import com.kiwi.server.dto.response.MessageResponse;
import com.kiwi.server.dto.response.SendMessageResponse;
import com.kiwi.server.model.Message;
import com.kiwi.server.model.MessagePage;
import com.kiwi.server.model.SendResult;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessageViewMapperTest {
    @Test
    void mapsMessageFieldsVerbatim() {
        Message message = new Message();
        message.setMessageId(4L);
        message.setConversationId(8L);
        message.setCiphertext("  cipher\n+/=  ");
        message.setIv("iv+/=");
        message.setMessageType(MessageType.TEXT);
        message.setClientMsgId("client-1");
        message.setCreatedAt(Instant.parse("2026-10-28T12:00:00Z"));

        MessageResponse response = MessageViewMapper.toResponse(message);

        assertEquals(4L, response.getMessageId());
        assertEquals(8L, response.getConversationId());
        assertEquals("  cipher\n+/=  ", response.getCiphertext());
        assertEquals("iv+/=", response.getIv());
        assertEquals("TEXT", response.getMessageType());
        assertEquals("client-1", response.getClientMsgId());
    }

    @Test
    void mapsSendAndPageResponses() {
        Message message = new Message();
        message.setMessageId(5L);
        message.setClientMsgId("client-2");
        message.setCreatedAt(Instant.parse("2026-10-28T12:00:01Z"));

        SendMessageResponse send = MessageViewMapper.toSendResponse(
                new SendResult(message, true));
        assertEquals(5L, send.getMessageId());
        assertTrue(send.isDuplicate());

        MessagePageResponse page = MessageViewMapper.toPageResponse(
                new MessagePage(List.of(message), 5L, false));
        assertEquals(1, page.getMessages().size());
        assertEquals(5L, page.getNextCursor());
        assertEquals(false, page.isHasMore());
    }
}
