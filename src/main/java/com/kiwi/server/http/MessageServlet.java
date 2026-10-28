package com.kiwi.server.http;

import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.dto.MessagePageResponse;
import com.kiwi.server.dto.SendMessageRequest;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.MessagePage;
import com.kiwi.server.model.SendResult;
import com.kiwi.server.service.MessageService;
import com.kiwi.server.service.SendMessageCommand;
import com.kiwi.server.view.MessageViewMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opaque message routes.
 *
 * <ul>
 *   <li>{@code POST /api/messages}</li>
 *   <li>{@code GET /api/messages/{conversationId}?since=&limit=}</li>
 * </ul>
 */
public final class MessageServlet extends BaseServlet {
    private static final Logger logger = LoggerFactory.getLogger(MessageServlet.class);
    private static final int DEFAULT_LIMIT = 100;
    private static final int MAX_LIMIT = 500;

    private final MessageService messageService;

    public MessageServlet(MessageService messageService) {
        this.messageService = Objects.requireNonNull(messageService, "messageService");
    }

    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        String path = req.getPathInfo();
        if (path == null || path.isEmpty() || "/".equals(path)) {
            send(req, res);
            return;
        }

        String[] segments = path.substring(1).split("/", -1);
        if (segments.length == 1 && !segments[0].isEmpty()) {
            fetch(req, res, segments[0]);
            return;
        }
        throw new NotFoundException("Not found");
    }

    private void send(HttpServletRequest req, HttpServletResponse res) throws Exception {
        requireMethod(req, "POST");
        long senderId = requireUserId(req);
        SendMessageRequest body = readJson(req, SendMessageRequest.class);
        SendResult result = messageService.send(senderId,
                new SendMessageCommand(body.getConversationId(), body.getCiphertext(),
                        body.getIv(), body.getMessageType(), body.getClientMsgId()));
        logger.info("Message accepted conversationId={} messageId={} duplicate={}",
                body.getConversationId(), result.message().getMessageId(),
                result.duplicate());
        writeJson(res, 201, ApiResponse.ok(MessageViewMapper.toSendResponse(result)));
    }

    private void fetch(HttpServletRequest req, HttpServletResponse res, String rawId)
            throws Exception {
        requireMethod(req, "GET");
        long userId = requireUserId(req);
        long conversationId = parseConversationId(rawId);
        Long since = parseSince(req.getParameter("since"));
        int limit = parseLimit(req.getParameter("limit"));

        MessagePage page = messageService.fetch(userId, conversationId, since, limit);
        MessagePageResponse response = MessageViewMapper.toPageResponse(page);
        writeJson(res, 200, ApiResponse.ok(response));
        res.getWriter().flush();

        try {
            messageService.advanceCursor(userId, conversationId, page.nextCursor());
        } catch (RuntimeException e) {
            logger.warn("Could not advance cursor conversationId={} userId={}",
                    conversationId, userId);
        }
        logger.debug("Fetched messages conversationId={} userId={} count={}",
                conversationId, userId, response.getMessages().size());
    }

    private static long parseConversationId(String value) {
        try {
            long conversationId = Long.parseLong(value);
            if (conversationId <= 0) {
                throw new NumberFormatException("non-positive");
            }
            return conversationId;
        } catch (NumberFormatException e) {
            throw new ValidationException("Invalid conversation ID");
        }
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
