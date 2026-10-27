package com.kiwi.server.model;

import java.time.Instant;

/**
 * Metadata for one opaque ciphertext blob. The blob itself lives on disk.
 *
 * <p>There is deliberately no uploader field: the server must not learn who
 * uploaded a file.</p>
 */
public class FileAttachment {
    private long fileId;
    private String storagePath;
    private long ciphertextSize;
    private Instant createdAt;
    private Instant lastDownloadedAt;

    public long getFileId() {
        return fileId;
    }

    public void setFileId(long fileId) {
        this.fileId = fileId;
    }

    public String getStoragePath() {
        return storagePath;
    }

    public void setStoragePath(String storagePath) {
        this.storagePath = storagePath;
    }

    public long getCiphertextSize() {
        return ciphertextSize;
    }

    public void setCiphertextSize(long ciphertextSize) {
        this.ciphertextSize = ciphertextSize;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getLastDownloadedAt() {
        return lastDownloadedAt;
    }

    public void setLastDownloadedAt(Instant lastDownloadedAt) {
        this.lastDownloadedAt = lastDownloadedAt;
    }
}
