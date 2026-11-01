package com.kiwi.server.http;

import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.dto.MessagePageResponse;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.MessagePage;
import com.kiwi.server.service.MessageService;
import com.kiwi.server.view.MessageViewMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Objects;

/**
 * Global synchronization stream: every conversation the caller belongs to,
 * ordered by global message id. The cursor is client-managed.
 */
public final class SyncServlet extends BaseServlet {
    private static final int DEFAULT_LIMIT = 100;
    private static final int MAX_LIMIT = 1000;

    private final MessageService messageService;

    public SyncServlet(MessageService messageService) {
        this.messageService = Objects.requireNonNull(messageService, "messageService");
    }

    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        requireMethod(req, "GET");
        long userId = requireUserId(req);
        Long since = parseSince(req.getParameter("since"));
        int limit = parseLimit(req.getParameter("limit"));

        MessagePage page = messageService.sync(userId, since, limit);
        MessagePageResponse response = MessageViewMapper.toPageResponse(page);
        writeJson(res, 200, ApiResponse.ok(response));
    }

    private static Long parseSince(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            long since = Long.parseLong(value);
            if (since < 0) {
                throw new NumberFormatException("negative");
            }
            return since;
        } catch (NumberFormatException e) {
            throw new ValidationException("since must be a non-negative integer");
        }
    }

    private static int parseLimit(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_LIMIT;
        }
        try {
            int limit = Integer.parseInt(value);
            if (limit < 1 || limit > MAX_LIMIT) {
                throw new NumberFormatException("out of range");
            }
            return limit;
        } catch (NumberFormatException e) {
            throw new ValidationException("limit must be between 1 and " + MAX_LIMIT);
        }
    }
}
