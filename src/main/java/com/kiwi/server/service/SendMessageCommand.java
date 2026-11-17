package com.kiwi.server.service;

import com.kiwi.server.model.MessageType;

public final class SendMessageCommand {
    private final long conversationId;
    private final String ciphertext;
    private final String iv;
    private final MessageType messageType;
    private final String clientMsgId;
    private final Long epoch;
    private final Long recipientId;

    public SendMessageCommand(long conversationId, String ciphertext, String iv, MessageType messageType, String clientMsgId, Long epoch, Long recipientId) {
        this.conversationId = conversationId;
        this.ciphertext = ciphertext;
        this.iv = iv;
        this.messageType = messageType;
        this.clientMsgId = clientMsgId;
        this.epoch = epoch;
        this.recipientId = recipientId;
    }

    public long getConversationId() {
        return conversationId;
    }

    public String getCiphertext() {
        return ciphertext;
    }

    public String getIv() {
        return iv;
    }

    public MessageType getMessageType() {
        return messageType;
    }

    public String getClientMsgId() {
        return clientMsgId;
    }

    public Long getEpoch() {
        return epoch;
    }

    public Long getRecipientId() {
        return recipientId;
    }
}
