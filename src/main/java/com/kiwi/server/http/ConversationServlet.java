package com.kiwi.server.http;

import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.dto.AddMemberRequest;
import com.kiwi.server.dto.ConversationResponse;
import com.kiwi.server.dto.CreateInviteRequest;
import com.kiwi.server.dto.DeleteConversationResponse;
import com.kiwi.server.dto.DirectConversationRequest;
import com.kiwi.server.dto.GroupConversationRequest;
import com.kiwi.server.dto.InviteResponse;
import com.kiwi.server.dto.JoinConversationRequest;
import com.kiwi.server.dto.KickMemberResponse;
import com.kiwi.server.dto.LeaveConversationResponse;
import com.kiwi.server.dto.RevokeInviteResponse;
import com.kiwi.server.dto.UpdateMetaRequest;
import com.kiwi.server.exception.MethodNotAllowedException;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.invite.GroupInviteService;
import com.kiwi.server.invite.IssuedInvite;
import com.kiwi.server.model.ConversationDetails;
import com.kiwi.server.service.ConversationService;
import com.kiwi.server.service.KickResult;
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
 *   <li>{@code POST/DELETE /api/conversations/{id}/invites}</li>
 *   <li>{@code POST /api/conversations/join}</li>
 * </ul>
 */
public final class ConversationServlet extends BaseServlet {
    private static final Logger logger = LoggerFactory.getLogger(ConversationServlet.class);
    private static final String DIRECT = "direct";
    private static final String GROUP = "group";
    private static final String JOIN = "join";
    private static final String INVITES = "invites";
    private static final String META = "meta";
    private static final String LEAVE = "leave";
    private static final String MEMBERS = "members";

    private final ConversationService conversationService;
    private final GroupInviteService groupInviteService;

    public ConversationServlet(ConversationService conversationService,
                               GroupInviteService groupInviteService) {
        this.conversationService = Objects.requireNonNull(conversationService,
                "conversationService");
        this.groupInviteService = Objects.requireNonNull(groupInviteService,
                "groupInviteService");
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
            } else if (JOIN.equals(segments[0])) {
                join(req, res);
            } else if ("DELETE".equalsIgnoreCase(req.getMethod())) {
                deleteGroup(req, res, segments[0]);
            } else {
                get(req, res, segments[0]);
            }
            return;
        }

        if (segments.length == 2 && !segments[0].isEmpty()) {
            if (META.equals(segments[1])) {
                updateMeta(req, res, segments[0]);
                return;
            }
            if (MEMBERS.equals(segments[1])) {
                addMember(req, res, segments[0]);
                return;
            }
            if (INVITES.equals(segments[1])) {
                invite(req, res, segments[0]);
                return;
            }
            if (LEAVE.equals(segments[1])) {
                leave(req, res, segments[0]);
                return;
            }
        }

        if (segments.length == 3 && MEMBERS.equals(segments[1])
                && !segments[0].isEmpty() && !segments[2].isEmpty()) {
            kick(req, res, segments[0], segments[2]);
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

    private void addMember(HttpServletRequest req, HttpServletResponse res, String rawId)
            throws Exception {
        requireMethod(req, "POST");
        long callerId = requireUserId(req);
        long conversationId = parseConversationId(rawId);
        AddMemberRequest body = readJson(req, AddMemberRequest.class);
        ConversationDetails details = conversationService.addMember(callerId,
                conversationId, body.userId());
        logger.info("Group member added callerId={} conversationId={} userId={}",
                callerId, conversationId, body.userId());
        writeJson(res, 200, ApiResponse.ok(ConversationViewMapper.toResponse(details)));
    }

    private void join(HttpServletRequest req, HttpServletResponse res) throws Exception {
        requireMethod(req, "POST");
        long callerId = requireUserId(req);
        JoinConversationRequest body = readJson(req, JoinConversationRequest.class);
        ConversationDetails details = groupInviteService.join(callerId, body.code());
        logger.info("Joined group by invite callerId={} conversationId={}",
                callerId, details.getConversation().getConversationId());
        writeJson(res, 200, ApiResponse.ok(ConversationViewMapper.toResponse(details)));
    }

    private void invite(HttpServletRequest req, HttpServletResponse res, String rawId)
            throws Exception {
        long callerId = requireUserId(req);
        long conversationId = parseConversationId(rawId);
        if ("POST".equalsIgnoreCase(req.getMethod())) {
            CreateInviteRequest body = req.getContentLengthLong() <= 0
                    ? new CreateInviteRequest(null)
                    : readJson(req, CreateInviteRequest.class);
            IssuedInvite issued = groupInviteService.mint(callerId, conversationId,
                    body.expiresInMinutes());
            res.setHeader("Cache-Control", "no-store");
            writeJson(res, 201, ApiResponse.ok(new InviteResponse(issued.inviteId(),
                    conversationId, issued.code(), issued.expiresAt())));
            return;
        }
        if ("DELETE".equalsIgnoreCase(req.getMethod())) {
            groupInviteService.revoke(callerId, conversationId);
            writeJson(res, 200, ApiResponse.ok(
                    new RevokeInviteResponse(conversationId, true)));
            return;
        }
        throw new MethodNotAllowedException("POST, DELETE");
    }

    private void leave(HttpServletRequest req, HttpServletResponse res, String rawId)
            throws Exception {
        requireMethod(req, "POST");
        long callerId = requireUserId(req);
        long conversationId = parseConversationId(rawId);
        conversationService.leave(callerId, conversationId);
        writeJson(res, 200, ApiResponse.ok(
                new LeaveConversationResponse(conversationId, true)));    }

    private void kick(HttpServletRequest req, HttpServletResponse res, String rawId,
                      String rawTargetUserId) throws Exception {
        requireMethod(req, "DELETE");
        long callerId = requireUserId(req);
        long conversationId = parseConversationId(rawId);
        long targetUserId = parseUserId(rawTargetUserId);
        KickResult result = conversationService.kick(callerId, conversationId,
                targetUserId);
        writeJson(res, 200, ApiResponse.ok(new KickMemberResponse(
                result.conversationId(), result.memberIds(), result.epoch(),
                result.removedUserId())));
    }

    private void deleteGroup(HttpServletRequest req, HttpServletResponse res, String rawId)
            throws Exception {
        requireMethod(req, "DELETE");
        long callerId = requireUserId(req);
        long conversationId = parseConversationId(rawId);
        conversationService.deleteGroup(callerId, conversationId);
        writeJson(res, 200, ApiResponse.ok(
                new DeleteConversationResponse(conversationId, true)));
    }

    private static long parseUserId(String value) {
        try {
            long userId = Long.parseLong(value);
            if (userId <= 0) {
                throw new NumberFormatException("non-positive");
            }
            return userId;
        } catch (NumberFormatException e) {
            throw new ValidationException("Invalid user ID");
        }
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
