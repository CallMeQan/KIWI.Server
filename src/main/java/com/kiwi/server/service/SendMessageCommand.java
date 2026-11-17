package com.kiwi.server.service;

import com.kiwi.server.model.MessageType;

public record SendMessageCommand(long conversationId, String ciphertext, String iv,
                                 MessageType messageType, String clientMsgId,
                                 Long epoch, Long recipientId) {
}
