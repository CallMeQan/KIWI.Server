package com.kiwi.server.service;

import com.kiwi.server.dao.FileAttachmentDao;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.PayloadTooLargeException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.FileAttachment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileServiceTest {
    private static final long MAX_BYTES = 1024;

    @TempDir
    Path uploadRoot;

    private FakeFileAttachmentDao dao;
    private FileService fileService;

    @BeforeEach
    void setUp() {
        dao = new FakeFileAttachmentDao();
        fileService = new FileServiceImpl(dao, uploadRoot, MAX_BYTES);
    }

    @Test
    void fiveMebibytesRoundTripByteIdentically() throws IOException {
        fileService = new FileServiceImpl(dao, uploadRoot, 5L * 1024 * 1024);
        byte[] original = new byte[5 * 1024 * 1024];
        new Random(42L).nextBytes(original);

        FileAttachment stored = fileService.store(
                new ByteArrayInputStream(original), original.length);

        assertTrue(stored.getFileId() > 0);
        assertNotNull(stored.getCreatedAt());
        assertEquals(original.length, stored.getCiphertextSize());
        assertTrue(stored.getStoragePath().startsWith("files/"));
        assertTrue(stored.getStoragePath().endsWith(".bin"));
        assertEquals(1, storedFiles().length);

        FileDownload download = fileService.open(stored.getFileId());

        assertEquals(original.length, download.getSize());
        assertArrayEquals(original, Files.readAllBytes(download.getPath()));
    }

    @Test
    void streamOverTheLimitLeavesNoFiles() throws IOException {
        byte[] tooLarge = new byte[(int) MAX_BYTES + 1];

        assertThrows(PayloadTooLargeException.class,
                () -> fileService.store(new ByteArrayInputStream(tooLarge), -1));

        assertEquals(0, storedFiles().length);
    }

    @Test
    void declaredLengthOverTheLimitIsRejectedBeforeReading() {
        InputStream exploding = new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("Body must not be read");
            }
        };

        assertThrows(PayloadTooLargeException.class,
                () -> fileService.store(exploding, MAX_BYTES + 1));
    }

    @Test
    void emptyBodyIsRejectedAndLeavesNoFiles() throws IOException {
        assertThrows(ValidationException.class,
                () -> fileService.store(new ByteArrayInputStream(new byte[0]), -1));
        assertThrows(ValidationException.class,
                () -> fileService.store(new ByteArrayInputStream(new byte[0]), 0));

        assertEquals(0, storedFiles().length);
    }

    @Test
    void insertFailureDeletesTheWrittenFile() throws IOException {
        dao.failInsert = true;

        assertThrows(IllegalStateException.class,
                () -> fileService.store(new ByteArrayInputStream(new byte[16]), 16));

        assertEquals(0, storedFiles().length);
    }

    @Test
    void missingRowBlobAndUnsafePathAreNotFound() {
        assertThrows(NotFoundException.class, () -> fileService.open(999L));

        dao.rows.put(1L, attachment(1L, "files/missing.bin", 10));
        assertThrows(NotFoundException.class, () -> fileService.open(1L));

        dao.rows.put(2L, attachment(2L, "../secret.bin", 10));
        assertThrows(NotFoundException.class, () -> fileService.open(2L));
    }

    @Test
    void sizeMismatchIsNotFound() throws IOException {
        Path stored = uploadRoot.resolve("files").resolve("short.bin");
        Files.createDirectories(stored.getParent());
        Files.write(stored, new byte[3]);
        dao.rows.put(3L, attachment(3L, "files/short.bin", 10));

        assertThrows(NotFoundException.class, () -> fileService.open(3L));
    }

    @Test
    void markDownloadedDelegatesToTheDao() {
        fileService.markDownloaded(7L);

        assertEquals(7L, dao.markedDownloaded);
    }

    private Path[] storedFiles() throws IOException {
        Path filesDir = uploadRoot.resolve("files");
        if (Files.notExists(filesDir)) {
            return new Path[0];
        }
        try (var paths = Files.list(filesDir)) {
            return paths.toArray(Path[]::new);
        }
    }

    private static FileAttachment attachment(long fileId, String storagePath, long size) {
        FileAttachment attachment = new FileAttachment();
        attachment.setFileId(fileId);
        attachment.setStoragePath(storagePath);
        attachment.setCiphertextSize(size);
        return attachment;
    }

    private static final class FakeFileAttachmentDao implements FileAttachmentDao {
        private final AtomicLong ids = new AtomicLong();
        private final Map<Long, FileAttachment> rows = new HashMap<>();
        private boolean failInsert;
        private long markedDownloaded;

        @Override
        public FileAttachment insert(FileAttachment attachment) {
            if (failInsert) {
                throw new IllegalStateException("simulated insert failure");
            }
            attachment.setFileId(ids.incrementAndGet());
            attachment.setCreatedAt(Instant.now());
            rows.put(attachment.getFileId(), attachment);
            return attachment;
        }

        @Override
        public Optional<FileAttachment> findById(long fileId) {
            return Optional.ofNullable(rows.get(fileId));
        }

        @Override
        public boolean markDownloaded(long fileId) {
            markedDownloaded = fileId;
            return true;
        }

        @Override
        public boolean deleteById(long fileId) {
            return rows.remove(fileId) != null;
        }
    }
}
