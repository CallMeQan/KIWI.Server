package com.kiwi.server.dao;

import com.kiwi.server.model.FileAttachment;

import java.util.Optional;

public interface FileAttachmentDao {
    FileAttachment insert(FileAttachment attachment);

    Optional<FileAttachment> findById(long fileId);

    boolean markDownloaded(long fileId);

    boolean deleteById(long fileId);
}
