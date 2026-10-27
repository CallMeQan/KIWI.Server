package com.kiwi.server;

import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.FileAttachmentDao;
import com.kiwi.server.dao.FileAttachmentDaoImpl;
import com.kiwi.server.model.FileAttachment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FileAttachmentDaoIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private FileAttachmentDao fileAttachmentDao;
    private long fileId;

    @BeforeEach
    void setUp() {
        String url = System.getenv("KIWI_TEST_DB_URL");
        String user = System.getenv("KIWI_TEST_DB_USER");
        String password = System.getenv("KIWI_TEST_DB_PASSWORD");

        assumeTrue(url != null && !url.isBlank()
                        && user != null && !user.isBlank()
                        && password != null && !password.isBlank(),
                "KIWI_TEST_DB_URL, KIWI_TEST_DB_USER, and "
                        + "KIWI_TEST_DB_PASSWORD are not set");

        AppConfig config = AppConfig.of(0, url, user, password, JWT_SECRET,
                Path.of("."), 1440);
        Database database = new Database(config);
        fileAttachmentDao = new FileAttachmentDaoImpl(database);
    }

    @AfterEach
    void tearDown() {
        if (fileAttachmentDao != null && fileId > 0) {
            fileAttachmentDao.deleteById(fileId);
        }
    }

    @Test
    void insertFindMarkAndDelete() {
        FileAttachment attachment = new FileAttachment();
        attachment.setStoragePath("files/it-" + UUID.randomUUID() + ".bin");
        attachment.setCiphertextSize(1234L);

        FileAttachment inserted = fileAttachmentDao.insert(attachment);
        fileId = inserted.getFileId();

        assertTrue(fileId > 0);
        assertNotNull(inserted.getCreatedAt());
        assertNull(inserted.getLastDownloadedAt());

        FileAttachment found = fileAttachmentDao.findById(fileId).orElseThrow();
        assertEquals(attachment.getStoragePath(), found.getStoragePath());
        assertEquals(1234L, found.getCiphertextSize());
        assertEquals(inserted.getCreatedAt(), found.getCreatedAt());

        assertTrue(fileAttachmentDao.markDownloaded(fileId));
        FileAttachment downloaded = fileAttachmentDao.findById(fileId).orElseThrow();
        assertNotNull(downloaded.getLastDownloadedAt());
        assertFalse(fileAttachmentDao.markDownloaded(fileId));

        assertTrue(fileAttachmentDao.deleteById(fileId));
        assertEquals(Optional.empty(), fileAttachmentDao.findById(fileId));
        assertFalse(fileAttachmentDao.deleteById(fileId));
        fileId = 0;
    }

    @Test
    void unknownFileIdIsEmpty() {
        assertTrue(fileAttachmentDao.findById(Long.MAX_VALUE).isEmpty());
        assertFalse(fileAttachmentDao.markDownloaded(Long.MAX_VALUE));
        assertFalse(fileAttachmentDao.deleteById(Long.MAX_VALUE));
    }
}
