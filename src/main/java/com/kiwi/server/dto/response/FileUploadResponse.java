package com.kiwi.server.dto.response;

/**
 * Response body for an opaque ciphertext upload.
 */
public class FileUploadResponse {
    private long fileId;
    private long size;

    public FileUploadResponse() {
    }

    public FileUploadResponse(long fileId, long size) {
        this.fileId = fileId;
        this.size = size;
    }

    public long getFileId() {
        return fileId;
    }

    public void setFileId(long fileId) {
        this.fileId = fileId;
    }

    public long getSize() {
        return size;
    }

    public void setSize(long size) {
        this.size = size;
    }
}
