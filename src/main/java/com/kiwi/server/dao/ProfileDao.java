package com.kiwi.server.dao;

import com.kiwi.server.model.Profile;

import java.util.Optional;

public interface ProfileDao {
    void insertEmpty(long userId);

    Optional<Profile> findByUserId(long userId);
}
