package com.kiwi.server.service;

import com.kiwi.server.dao.UserDao;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.User;

import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class UserServiceImpl implements UserService {
    private static final Logger logger = LoggerFactory.getLogger(UserServiceImpl.class);
    private static final int MAX_USERNAME_LENGTH = 100;

    private final UserDao userDao;

    public UserServiceImpl(UserDao userDao) {
        this.userDao = Objects.requireNonNull(userDao, "userDao");
    }

    @Override
    public UserSearchResult searchByUsername(String username) {
        String query = requireQuery(username);
        logger.debug("Searching user by exact username");
        User user = userDao.findByUsername(query)
                .filter(candidate -> !candidate.isDeleted())
                .orElseThrow(() -> new NotFoundException("User not found"));
        return new UserSearchResult(user.getId(), user.getUsername());
    }

    private static String requireQuery(String rawUsername) {
        if (rawUsername == null || rawUsername.isBlank()) {
            throw new ValidationException("username is required");
        }
        String username = rawUsername.trim();
        if (username.codePointCount(0, username.length()) > MAX_USERNAME_LENGTH) {
            throw new ValidationException("username must be at most "
                    + MAX_USERNAME_LENGTH + " characters");
        }
        return username;
    }
}
