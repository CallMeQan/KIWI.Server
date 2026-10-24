package com.callmeqan.repository;

import com.callmeqan.model.UserAccount;

import java.util.Optional;

public interface UserRepository {
    Optional<UserAccount> findByUsername(String username);

    /**
     * Stores a new user only if the username does not exist yet.
     *
     * @return true when the user was stored, false when the username is already taken
     */
    boolean create(UserAccount account);
}
