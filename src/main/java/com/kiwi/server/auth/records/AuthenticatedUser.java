package com.kiwi.server.auth.records;

import java.util.UUID;

public record AuthenticatedUser(long userId, String username, UUID sessionId) {
}
