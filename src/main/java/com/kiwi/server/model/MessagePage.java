package com.kiwi.server.model;

import java.util.List;

public record MessagePage(List<Message> messages, long nextCursor, boolean hasMore) {
}
