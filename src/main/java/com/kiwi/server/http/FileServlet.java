package com.kiwi.server.http;

import com.kiwi.server.delivery.DeliveryTokenService;
import com.kiwi.server.delivery.IssuedDeliveryToken;
import com.kiwi.server.dto.ApiResponse;
import com.kiwi.server.dto.DeliveryTokenResponse;
import com.kiwi.server.dto.FileUploadResponse;
import com.kiwi.server.exception.InvalidDeliveryTokenException;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.PayloadTooLargeException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.FileAttachment;
import com.kiwi.server.service.FileDownload;
import com.kiwi.server.service.FileService;
import com.kiwi.server.util.HttpUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opaque file routes.
 *
 * <ul>
 *   <li>{@code POST /api/files/token} — mint a single-use upload token (JWT).</li>
 *   <li>{@code POST /api/files} — upload ciphertext (delivery token).</li>
 *   <li>{@code GET /api/files/{fileId}} — download ciphertext (JWT).</li>
 * </ul>
 */
public final class FileServlet extends BaseServlet {
    private static final Logger logger = LoggerFactory.getLogger(FileServlet.class);
    private static final String TOKEN_PATH = "token";
    private static final String TOKEN_TYPE = "Delivery";
    private static final int COPY_BUFFER_BYTES = 64 * 1024;

    private final FileService fileService;
    private final DeliveryTokenService deliveryTokenService;
    private final long maxBytes;

    public FileServlet(FileService fileService,
                       DeliveryTokenService deliveryTokenService,
                       long maxBytes) {
        this.fileService = Objects.requireNonNull(fileService, "fileService");
        this.deliveryTokenService = Objects.requireNonNull(deliveryTokenService,
                "deliveryTokenService");
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
        this.maxBytes = maxBytes;
    }

    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        String path = req.getPathInfo();
        if (path == null || path.isEmpty()) {
            upload(req, res);
            return;
        }
        if ("/".equals(path)) {
            throw new NotFoundException("Not found");
        }

        String[] segments = path.substring(1).split("/", -1);
        if (segments.length == 1 && TOKEN_PATH.equals(segments[0])) {
            mintToken(req, res);
            return;
        }
        if (segments.length == 1 && !segments[0].isEmpty()) {
            download(req, res, segments[0]);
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

    private void upload(HttpServletRequest req, HttpServletResponse res) throws Exception {
        requireMethod(req, "POST");

        String rawToken = HttpUtil.extractDeliveryToken(req);
        if (rawToken == null) {
            throw new InvalidDeliveryTokenException();
        }

        long declaredLength = req.getContentLengthLong();
        if (declaredLength > maxBytes) {
            throw new PayloadTooLargeException("File is too large");
        }
        if (!deliveryTokenService.consume(rawToken)) {
            throw new InvalidDeliveryTokenException();
        }

        FileAttachment stored = fileService.store(req.getInputStream(), declaredLength);
        logger.info("Uploaded file fileId={} size={}", stored.getFileId(),
                stored.getCiphertextSize());
        writeJson(res, 201, ApiResponse.ok(new FileUploadResponse(
                stored.getFileId(), stored.getCiphertextSize())));
    }

    private void download(HttpServletRequest req, HttpServletResponse res, String rawFileId)
            throws Exception {
        requireMethod(req, "GET");

        long fileId = parseFileId(rawFileId);
        FileDownload download = fileService.open(fileId);

        res.setStatus(200);
        res.setContentType("application/octet-stream");
        res.setContentLengthLong(download.size());
        res.setHeader("Cache-Control", "no-store");
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Content-Disposition", "attachment");

        try (InputStream in = Files.newInputStream(download.path());
             OutputStream out = res.getOutputStream()) {
            copy(in, out);
        }

        try {
            fileService.markDownloaded(fileId);
        } catch (RuntimeException e) {
            logger.warn("Could not mark file downloaded fileId={}", fileId);
        }
        logger.info("Downloaded file fileId={} size={}", download.fileId(), download.size());
    }

    private static long parseFileId(String value) {
        try {
            long fileId = Long.parseLong(value);
            if (fileId <= 0) {
                throw new NumberFormatException("non-positive");
            }
            return fileId;
        } catch (NumberFormatException e) {
            throw new ValidationException("Invalid file ID");
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[COPY_BUFFER_BYTES];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        out.flush();
    }
}
