package com.kiwi.server.auth.records;

import com.kiwi.server.model.Profile;
import com.kiwi.server.model.User;

public record UserAccount(User user, Profile profile) {
}
