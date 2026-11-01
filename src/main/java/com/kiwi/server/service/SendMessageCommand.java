package com.kiwi.server.service;

public record SendMessageCommand(long conversationId, String ciphertext, String iv,
                                 String messageType, String clientMsgId,
                                 Long epoch, Long recipientId) {
}
