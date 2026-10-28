package com.kiwi.server.dto;

import com.kiwi.server.model.Message;
import com.kiwi.server.model.SendResult;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/**
 * WebSocket envelope. Null fields are omitted on the wire.
 */
public class WsEnvelope {
    private String type;
    private Long conversationId;
    private Long messageId;
    private String clientMsgId;
    private String ciphertext;
    private String iv;
    private String messageType;
    private Instant createdAt;
    private Boolean duplicate;
    private String error;
    private String reason;
    private List<Long> memberIds;

    public static WsEnvelope ping() {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "PING";
        return envelope;
    }

    public static WsEnvelope pong() {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "PONG";
        return envelope;
    }

    public static WsEnvelope message(Message message) {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "MESSAGE";
        envelope.conversationId = message.getConversationId();
        envelope.messageId = message.getMessageId();
        envelope.clientMsgId = message.getClientMsgId();
        envelope.ciphertext = message.getCiphertext();
        envelope.iv = message.getIv();
        envelope.messageType = message.getMessageType();
        envelope.createdAt = message.getCreatedAt();
        return envelope;
    }

    public static WsEnvelope ack(SendResult result) {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "ACK";
        envelope.conversationId = result.message().getConversationId();
        envelope.messageId = result.message().getMessageId();
        envelope.clientMsgId = result.message().getClientMsgId();
        envelope.createdAt = result.message().getCreatedAt();
        envelope.duplicate = result.duplicate();
        return envelope;
    }

    public static WsEnvelope error(String error, String clientMsgId) {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "ERROR";
        envelope.error = error;
        envelope.clientMsgId = clientMsgId;
        return envelope;
    }

    public static WsEnvelope changed(long conversationId, Collection<Long> memberIds,
                                     String reason) {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "CONVERSATION_CHANGED";
        envelope.conversationId = conversationId;
        envelope.memberIds = List.copyOf(memberIds);
        envelope.reason = reason;
        return envelope;
    }

    public static WsEnvelope removed(long conversationId, String reason) {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "CONVERSATION_REMOVED";
        envelope.conversationId = conversationId;
        envelope.reason = reason;
        return envelope;
    }

    public static WsEnvelope deleted(long conversationId) {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "CONVERSATION_DELETED";
        envelope.conversationId = conversationId;
        return envelope;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public Long getConversationId() {
        return conversationId;
    }

    public void setConversationId(Long conversationId) {
        this.conversationId = conversationId;
    }

    public Long getMessageId() {
        return messageId;
    }

    public void setMessageId(Long messageId) {
        this.messageId = messageId;
    }

    public String getClientMsgId() {
        return clientMsgId;
    }

    public void setClientMsgId(String clientMsgId) {
        this.clientMsgId = clientMsgId;
    }

    public String getCiphertext() {
        return ciphertext;
    }

    public void setCiphertext(String ciphertext) {
        this.ciphertext = ciphertext;
    }

    public String getIv() {
        return iv;
    }

    public void setIv(String iv) {
        this.iv = iv;
    }

    public String getMessageType() {
        return messageType;
    }

    public void setMessageType(String messageType) {
        this.messageType = messageType;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Boolean getDuplicate() {
        return duplicate;
    }

    public void setDuplicate(Boolean duplicate) {
        this.duplicate = duplicate;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public List<Long> getMemberIds() {
        return memberIds;
    }

    public void setMemberIds(List<Long> memberIds) {
        this.memberIds = memberIds;
    }
}
