package com.kiwi.server.http;

import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.dto.KeyBundleRequest;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.KeyBundle;
import com.kiwi.server.service.KeyService;
import com.kiwi.server.view.KeyViewMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Public key bundle routes.
 *
 * <p>{@code GET /bundle/{userId}} is canonical; {@code GET /{userId}} is a
 * temporary compatibility alias. Both call the same handler.</p>
 */
public final class KeyBundleServlet extends BaseServlet {
    private static final Logger logger = LoggerFactory.getLogger(KeyBundleServlet.class);
    private static final String BUNDLE = "bundle";

    private final KeyService keyService;

    public KeyBundleServlet(KeyService keyService) {
        this.keyService = Objects.requireNonNull(keyService, "keyService");
    }

    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        String path = req.getPathInfo();
        if (path == null || path.isEmpty() || "/".equals(path)) {
            throw new NotFoundException("Not found");
        }

        String[] segments = path.substring(1).split("/", -1);
        if (segments.length == 1) {
            if (BUNDLE.equals(segments[0])) {
                putBundle(req, res);
            } else {
                getBundle(req, res, segments[0]);
            }
            return;
        }

        if (segments.length == 2 && BUNDLE.equals(segments[0])
                && !segments[1].isEmpty()) {
            getBundle(req, res, segments[1]);
            return;
        }

        throw new NotFoundException("Not found");
    }

    private void putBundle(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        requireMethod(req, "PUT");
        KeyBundleRequest body = readJson(req, KeyBundleRequest.class);
        long userId = requireUserId(req);
        KeyBundle bundle = keyService.upload(userId, body.getIdentityKey(),
                body.getSignedPreKey(), body.getPreKeySignature());
        logger.info("Key bundle uploaded userId={}", userId);
        writeJson(res, 200, ApiResponse.ok(KeyViewMapper.toResponse(bundle)));
    }

    private void getBundle(HttpServletRequest req, HttpServletResponse res, String rawUserId)
            throws Exception {
        requireMethod(req, "GET");
        long userId = parseUserId(rawUserId);
        KeyBundle bundle = keyService.get(userId);
        logger.debug("Key bundle fetched targetUserId={}", userId);
        writeJson(res, 200, ApiResponse.ok(KeyViewMapper.toResponse(bundle)));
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
}
