package com.kiwi.server.dao;

import com.kiwi.server.model.KeyBundle;

import java.util.Optional;

public interface KeyBundleDao {
    /**
     * Inserts the bundle or replaces every key value for the user.
     */
    KeyBundle upsert(KeyBundle bundle);

    /**
     * Returns the bundle only when the owning user is not soft-deleted.
     */
    Optional<KeyBundle> findByUserId(long userId);
}
