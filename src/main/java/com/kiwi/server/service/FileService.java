package com.kiwi.server.service;

import com.kiwi.server.model.FileAttachment;

import java.io.InputStream;

public interface FileService {

    FileAttachment store(InputStream body, long declaredLength);

    FileDownload open(long fileId);

    void markDownloaded(long fileId);
}
