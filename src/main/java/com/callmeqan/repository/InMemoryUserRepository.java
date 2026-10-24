package com.callmeqan.repository;

import com.callmeqan.model.UserAccount;

import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * In-memory user store used until the Oracle JDBC repository is added.
 */
public class InMemoryUserRepository implements UserRepository {
    private final ConcurrentMap<String, UserAccount> users = new ConcurrentHashMap<>();

    @Override
    public Optional<UserAccount> findByUsername(String username) {
        if (username == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(users.get(key(username)));
    }

    @Override
    public boolean create(UserAccount account) {
        return users.putIfAbsent(key(account.username()), account) == null;
    }

    private static String key(String username) {
        return username.toLowerCase(Locale.ROOT);
    }
}
