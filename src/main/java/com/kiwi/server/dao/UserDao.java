package com.kiwi.server.dao;

import com.kiwi.server.model.User;

import java.util.Optional;

public interface UserDao {
    User insert(User user);

    Optional<User> findById(long userId);

    Optional<User> findByUsername(String username);

    boolean existsByUsername(String username);

    Optional<User> lockById(long userId);
}
