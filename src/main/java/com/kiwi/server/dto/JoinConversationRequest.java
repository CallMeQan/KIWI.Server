package com.kiwi.server.dto;

public record JoinConversationRequest(String code) {
    public String getCode() {
        return code;
    }
}
