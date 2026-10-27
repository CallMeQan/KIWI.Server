package com.kiwi.server.view;

import com.kiwi.server.auth.records.LoginResult;
import com.kiwi.server.auth.records.UserAccount;
import com.kiwi.server.dto.AuthResponse;
import com.kiwi.server.dto.UserResponse;
import com.kiwi.server.model.Profile;
import com.kiwi.server.model.User;

import java.util.Objects;

/**
 * Entity-to-DTO mapping. Entities are never serialized directly, so the
 * password hash cannot reach a response by accident.
 */
public final class AuthViewMapper {
    private static final String TOKEN_TYPE = "Bearer";

    private AuthViewMapper() {
    }

    public static UserResponse toUserResponse(UserAccount account) {
        Objects.requireNonNull(account, "account");
        User user = Objects.requireNonNull(account.user(), "user");
        Profile profile = account.profile();
        String displayName = profile == null ? null : profile.getDisplayName();
        return new UserResponse(user.getId(), user.getUsername(), displayName,
                user.getCreatedAt());
    }

    public static AuthResponse toAuthResponse(LoginResult result) {
        Objects.requireNonNull(result, "result");
        User user = Objects.requireNonNull(result.user(), "user");
        return new AuthResponse(user.getId(), user.getUsername(), result.token(),
                TOKEN_TYPE, result.expiresAt());
    }
}
