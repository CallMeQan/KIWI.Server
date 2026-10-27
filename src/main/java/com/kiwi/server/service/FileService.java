package com.kiwi.server.service;

import com.kiwi.server.model.FileAttachment;

import java.io.InputStream;

public interface FileService {
    /**
     * Stores an opaque ciphertext stream and inserts its metadata.
     *
     * @param declaredLength declared Content-Length, or a negative value when
     *                       the request is chunked
     */
    FileAttachment store(InputStream body, long declaredLength);

    /**
     * Resolves a stored blob for download.
     *
     * @throws com.kiwi.server.exception.NotFoundException when the row, blob,
     *         or a safe path is missing
     */
    FileDownload open(long fileId);

    void markDownloaded(long fileId);
}
