package com.kiwi.server.service.auth;

public interface PasswordHasher {
    String hash(String rawPassword);

    boolean verify(String rawPassword, String passwordHash);
}
