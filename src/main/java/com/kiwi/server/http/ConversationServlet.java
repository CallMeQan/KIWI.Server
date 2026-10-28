package com.kiwi.server.http;

import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.dto.ConversationResponse;
import com.kiwi.server.dto.DirectConversationRequest;
import com.kiwi.server.dto.GroupConversationRequest;
import com.kiwi.server.dto.UpdateMetaRequest;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.ConversationDetails;
import com.kiwi.server.service.ConversationService;
import com.kiwi.server.view.ConversationViewMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Conversation routes.
 *
 * <ul>
 *   <li>{@code POST /api/conversations/direct}</li>
 *   <li>{@code POST /api/conversations/group}</li>
 *   <li>{@code GET /api/conversations}</li>
 *   <li>{@code GET /api/conversations/{id}}</li>
 *   <li>{@code PUT /api/conversations/{id}/meta}</li>
 * </ul>
 */
public final class ConversationServlet extends BaseServlet {
    private static final Logger logger = LoggerFactory.getLogger(ConversationServlet.class);
    private static final String DIRECT = "direct";
    private static final String GROUP = "group";
    private static final String META = "meta";

    private final ConversationService conversationService;

    public ConversationServlet(ConversationService conversationService) {
        this.conversationService = Objects.requireNonNull(conversationService,
                "conversationService");
    }

    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        String path = req.getPathInfo();
        if (path == null || path.isEmpty() || "/".equals(path)) {
            list(req, res);
            return;
        }

        String[] segments = path.substring(1).split("/", -1);
        if (segments.length == 1 && !segments[0].isEmpty()) {
            if (DIRECT.equals(segments[0])) {
                createDirect(req, res);
            } else if (GROUP.equals(segments[0])) {
                createGroup(req, res);
            } else {
                get(req, res, segments[0]);
            }
            return;
        }

        if (segments.length == 2 && META.equals(segments[1])
                && !segments[0].isEmpty()) {
            updateMeta(req, res, segments[0]);
            return;
        }

        throw new NotFoundException("Not found");
    }

    private void createDirect(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        requireMethod(req, "POST");
        long callerId = requireUserId(req);
        DirectConversationRequest body = readJson(req, DirectConversationRequest.class);
        ConversationDetails details = conversationService.createDirect(callerId,
                body.getPeerId());
        logger.info("Direct conversation ready callerId={} conversationId={}",
                callerId, details.getConversation().getConversationId());
        writeJson(res, 200, ApiResponse.ok(ConversationViewMapper.toResponse(details)));
    }

    private void createGroup(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        requireMethod(req, "POST");
        long callerId = requireUserId(req);
        GroupConversationRequest body = readJson(req, GroupConversationRequest.class);
        ConversationDetails details = conversationService.createGroup(callerId,
                body.getEncryptedMeta());
        logger.info("Group conversation created callerId={} conversationId={}",
                callerId, details.getConversation().getConversationId());
        writeJson(res, 201, ApiResponse.ok(ConversationViewMapper.toResponse(details)));
    }

    private void list(HttpServletRequest req, HttpServletResponse res) throws Exception {
        requireMethod(req, "GET");
        long callerId = requireUserId(req);
        List<ConversationResponse> responses = new ArrayList<>();
        for (ConversationDetails details : conversationService.list(callerId)) {
            responses.add(ConversationViewMapper.toResponse(details));
        }
        logger.debug("Listed conversations callerId={} count={}", callerId,
                responses.size());
        writeJson(res, 200, ApiResponse.ok(responses));
    }

    private void get(HttpServletRequest req, HttpServletResponse res, String rawId)
            throws Exception {
        requireMethod(req, "GET");
        long callerId = requireUserId(req);
        long conversationId = parseConversationId(rawId);
        ConversationDetails details = conversationService.get(callerId, conversationId);
        logger.debug("Fetched conversation callerId={} conversationId={}",
                callerId, conversationId);
        writeJson(res, 200, ApiResponse.ok(ConversationViewMapper.toResponse(details)));
    }

    private void updateMeta(HttpServletRequest req, HttpServletResponse res, String rawId)
            throws Exception {
        requireMethod(req, "PUT");
        long callerId = requireUserId(req);
        long conversationId = parseConversationId(rawId);
        UpdateMetaRequest body = readJson(req, UpdateMetaRequest.class);
        ConversationDetails details = conversationService.updateMeta(callerId,
                conversationId, body.getEncryptedMeta());
        logger.info("Group metadata updated callerId={} conversationId={}",
                callerId, conversationId);
        writeJson(res, 200, ApiResponse.ok(ConversationViewMapper.toResponse(details)));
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
}
