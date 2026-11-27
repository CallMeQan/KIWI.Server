package com.kiwi.server.dao;

import com.kiwi.server.model.KeyBundle;

import java.util.Optional;

public interface KeyBundleDao {

    KeyBundle upsert(KeyBundle bundle);

    Optional<KeyBundle> findByUserId(long userId);
}
