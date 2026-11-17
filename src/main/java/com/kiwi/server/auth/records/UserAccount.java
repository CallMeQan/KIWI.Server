package com.kiwi.server.auth.records;

import com.kiwi.server.model.Profile;
import com.kiwi.server.model.User;

public final class UserAccount {
    private final User user;
    private final Profile profile;

    public UserAccount(User user, Profile profile) {
        this.user = user;
        this.profile = profile;
    }

    public User getUser() {
        return user;
    }

    public Profile getProfile() {
        return profile;
    }
}
