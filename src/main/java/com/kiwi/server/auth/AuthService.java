package com.kiwi.server.auth;

import java.util.UUID;

public interface AuthService {
    UserAccount register(String username, String password);

    LoginResult login(String username, String password);

    AuthenticatedUser authenticate(String token);

    UserAccount getAccount(long userId);

    void logout(long userId, UUID sessionId);
}
