package com.kiwi.server.service;

public interface UserService {
    /**
     * Finds one active user by exact username.
     *
     * @throws com.kiwi.server.exception.ValidationException when the query is
     *         blank or too long
     * @throws com.kiwi.server.exception.NotFoundException when no active user
     *         has that username
     */
    UserSearchResult searchByUsername(String username);
}
