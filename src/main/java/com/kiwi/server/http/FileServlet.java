package com.kiwi.server.http;

import com.kiwi.server.delivery.DeliveryTokenService;
import com.kiwi.server.delivery.IssuedDeliveryToken;
import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.dto.DeliveryTokenResponse;
import com.kiwi.server.exception.NotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * File routes. Stage 3 exposes only the authenticated token-mint endpoint;
 * upload and download are added in Stage 4.
 */
public final class FileServlet extends BaseServlet {
    private static final Logger logger = LoggerFactory.getLogger(FileServlet.class);
    private static final String TOKEN_PATH = "token";
    private static final String TOKEN_TYPE = "Delivery";

    private final DeliveryTokenService deliveryTokenService;

    public FileServlet(DeliveryTokenService deliveryTokenService) {
        this.deliveryTokenService = Objects.requireNonNull(deliveryTokenService,
                "deliveryTokenService");
    }

    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        String path = req.getPathInfo();
        if (path == null || path.isEmpty() || "/".equals(path)) {
            throw new NotFoundException("Not found");
        }

        String[] segments = path.substring(1).split("/", -1);
        if (segments.length == 1 && TOKEN_PATH.equals(segments[0])) {
            mintToken(req, res);
            return;
        }

        throw new NotFoundException("Not found");
    }

    private void mintToken(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        requireMethod(req, "POST");
        IssuedDeliveryToken issued = deliveryTokenService.issue();
        res.setHeader("Cache-Control", "no-store");
        logger.info("Minted file upload token");
        writeJson(res, 201, ApiResponse.ok(new DeliveryTokenResponse(
                issued.token(), TOKEN_TYPE, issued.expiresAt())));
    }
}
