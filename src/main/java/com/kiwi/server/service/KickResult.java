package com.kiwi.server.service;

import java.util.List;

public record KickResult(long conversationId, List<Long> memberIds,
                         long epoch, long removedUserId) {
}
