package com.kiwi.server.dto;

public record LoginRequest(String username, String password) {
    public String getUsername() {
        return username;
    }

    public String getPassword() {
        return password;
    }
}