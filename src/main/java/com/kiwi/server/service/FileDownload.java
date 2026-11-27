package com.kiwi.server.service;

import java.nio.file.Path;

public final class FileDownload {
    private final long fileId;
    private final Path path;
    private final long size;

    public FileDownload(long fileId, Path path, long size) {
        this.fileId = fileId;
        this.path = path;
        this.size = size;
    }

    public long getFileId() {
        return fileId;
    }

    public Path getPath() {
        return path;
    }

    public long getSize() {
        return size;
    }
}
