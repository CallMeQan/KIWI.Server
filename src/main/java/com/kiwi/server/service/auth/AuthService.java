package com.kiwi.server.service.auth;


import java.util.UUID;

public interface AuthService {
    LoginResult register(String username, String password,
                         String encryptionPublicKey,
                         String identitySigningPublicKey);

    LoginResult login(String username, String password);

    AuthenticatedUser authenticate(String token);

    UserAccount getAccount(long userId);

    void logout(long userId, UUID sessionId);
}
