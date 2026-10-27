package com.kiwi.server.service;

import com.kiwi.server.dao.FileAttachmentDao;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.PayloadTooLargeException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.FileAttachment;
import com.kiwi.server.util.FileUtil;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class FileServiceImpl implements FileService {
    private static final Logger logger = Logger.getLogger(FileServiceImpl.class.getName());
    private static final String FILE_NOT_FOUND = "File not found";
    private static final String STORED_FILES_DIR = "files";

    private final FileAttachmentDao fileAttachmentDao;
    private final Path uploadRoot;
    private final Path filesDir;
    private final long maxBytes;

    public FileServiceImpl(FileAttachmentDao fileAttachmentDao, Path uploadRoot,
                           long maxBytes) {
        this.fileAttachmentDao = Objects.requireNonNull(fileAttachmentDao,
                "fileAttachmentDao");
        this.uploadRoot = Objects.requireNonNull(uploadRoot, "uploadRoot")
                .toAbsolutePath().normalize();
        this.filesDir = this.uploadRoot.resolve(STORED_FILES_DIR);
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
        this.maxBytes = maxBytes;
    }

    @Override
    public FileAttachment store(InputStream body, long declaredLength) {
        Objects.requireNonNull(body, "body");
        logger.fine(() -> "Storing file declaredLength=" + declaredLength);
        if (declaredLength > maxBytes) {
            throw new PayloadTooLargeException("File is too large");
        }
        if (declaredLength == 0) {
            throw new ValidationException("File is empty");
        }

        Path temp = null;
        Path target = null;
        try {
            Files.createDirectories(filesDir);
            temp = FileUtil.createTempFile(filesDir);

            long size;
            try (OutputStream out = Files.newOutputStream(temp)) {
                size = FileUtil.streamWithLimit(body, out, maxBytes);
            }
            if (size == 0) {
                throw new ValidationException("File is empty");
            }

            String storedName = UUID.randomUUID() + ".bin";
            target = filesDir.resolve(storedName);
            FileUtil.moveAtomically(temp, target);
            temp = null;

            FileAttachment attachment = new FileAttachment();
            attachment.setStoragePath(STORED_FILES_DIR + "/" + storedName);
            attachment.setCiphertextSize(size);
            try {
                FileAttachment stored = fileAttachmentDao.insert(attachment);
                logger.info(() -> "Stored file fileId=" + stored.getFileId()
                        + " size=" + stored.getCiphertextSize());
                return stored;
            } catch (RuntimeException e) {
                logger.warning(() -> "Metadata insert failed; deleting stored file");
                FileUtil.deleteQuietly(target);
                throw e;
            }
        } catch (IOException e) {
            logger.log(Level.SEVERE, "Could not store file", e);
            throw new IllegalStateException("Could not store file", e);
        } finally {
            FileUtil.deleteQuietly(temp);
        }
    }

    @Override
    public FileDownload open(long fileId) {
        logger.fine(() -> "Opening file fileId=" + fileId);
        FileAttachment attachment = fileAttachmentDao.findById(fileId)
                .orElseThrow(() -> new NotFoundException(FILE_NOT_FOUND));

        Path path;
        try {
            path = FileUtil.resolveUnderRoot(uploadRoot, attachment.getStoragePath());
        } catch (IllegalArgumentException e) {
            throw new NotFoundException(FILE_NOT_FOUND);
        }

        try {
            if (!Files.isRegularFile(path)
                    || Files.size(path) != attachment.getCiphertextSize()) {
                throw new NotFoundException(FILE_NOT_FOUND);
            }
        } catch (NoSuchFileException e) {
            throw new NotFoundException(FILE_NOT_FOUND);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read stored file", e);
        }

        return new FileDownload(attachment.getFileId(), path,
                attachment.getCiphertextSize());
    }

    @Override
    public void markDownloaded(long fileId) {
        logger.fine(() -> "Marking file downloaded fileId=" + fileId);
        fileAttachmentDao.markDownloaded(fileId);
    }
}
