package com.kiwi.server.auth;

import com.kiwi.server.auth.records.AuthenticatedUser;
import com.kiwi.server.auth.records.LoginResult;
import com.kiwi.server.auth.records.UserAccount;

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
