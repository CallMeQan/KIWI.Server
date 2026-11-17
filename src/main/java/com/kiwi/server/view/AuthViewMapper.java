package com.kiwi.server.view;

import com.kiwi.server.auth.records.LoginResult;
import com.kiwi.server.auth.records.UserAccount;
import com.kiwi.server.dto.AuthResponse;
import com.kiwi.server.dto.UserResponse;
import com.kiwi.server.model.Profile;
import com.kiwi.server.model.User;


/**
 * Entity-to-DTO mapping. Entities are never serialized directly, so the
 * password hash cannot reach a response by accident.
 */
public final class AuthViewMapper {
    private static final String TOKEN_TYPE = "Bearer";

    private AuthViewMapper() {
    }

    public static UserResponse toUserResponse(UserAccount account) {
        User user = account.getUser();
        Profile profile = account.getProfile();
        String displayName = profile == null ? null : profile.getDisplayName();
        return new UserResponse(user.getId(), user.getUsername(), displayName,
                user.getCreatedAt());
    }

    public static AuthResponse toAuthResponse(LoginResult result) {
        User user = result.getUser();
        return new AuthResponse(user.getId(), user.getUsername(), result.getToken(),
                TOKEN_TYPE, result.getExpiresAt());
    }
}
