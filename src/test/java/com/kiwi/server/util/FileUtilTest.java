package com.kiwi.server.util;

import com.kiwi.server.exception.PayloadTooLargeException;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileUtilTest {
    @TempDir
    Path root;

    @Test
    void resolvesRelativePathsUnderTheRoot() throws IOException {
        Path filesDir = Files.createDirectories(root.resolve("files"));

        Path resolved = FileUtil.resolveUnderRoot(root, "files/blob.bin");

        assertEquals(filesDir.resolve("blob.bin").toAbsolutePath().normalize(), resolved);
    }

    @Test
    void rejectsAbsoluteTraversalAndEmptyPaths() {
        for (String unsafe : new String[]{
                null, "", "   ", "/etc/passwd", "..", "../secret",
                "files/../../secret", "files/../secret"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> FileUtil.resolveUnderRoot(root, unsafe));
        }
    }

    @Test
    void rejectsSymlinkedEntries() throws IOException {
        Path filesDir = Files.createDirectories(root.resolve("files"));
        Path outside = Files.createTempFile("outside-", ".bin");
        Path link = filesDir.resolve("link.bin");
        try {
            Files.createSymbolicLink(link, outside);
        } catch (IOException | UnsupportedOperationException e) {
            Assumptions.assumeTrue(false, "Symbolic links are not available");
            return;
        } finally {
            Files.deleteIfExists(outside);
        }

        assertThrows(IllegalArgumentException.class,
                () -> FileUtil.resolveUnderRoot(root, "files/link.bin"));
    }

    @Test
    void copiesExactlyAtTheLimitAndRejectsAboveIt() throws IOException {
        byte[] data = new byte[1024];
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        long copied = FileUtil.streamWithLimit(new ByteArrayInputStream(data), out,
                data.length);

        assertEquals(data.length, copied);
        assertEquals(data.length, out.size());

        ByteArrayOutputStream tooSmall = new ByteArrayOutputStream();
        assertThrows(PayloadTooLargeException.class,
                () -> FileUtil.streamWithLimit(new ByteArrayInputStream(data),
                        tooSmall, data.length - 1));
    }

    @Test
    void emptyStreamCopiesZeroBytes() throws IOException {
        assertEquals(0, FileUtil.streamWithLimit(new ByteArrayInputStream(new byte[0]),
                new ByteArrayOutputStream(), 10));
    }

    @Test
    void tempMoveAndQuietDeleteWork() throws IOException {
        Path filesDir = Files.createDirectories(root.resolve("files"));
        Path temp = FileUtil.createTempFile(filesDir);
        Files.writeString(temp, "ciphertext");
        Path target = filesDir.resolve("final.bin");

        FileUtil.moveAtomically(temp, target);

        assertTrue(Files.exists(target));
        assertEquals("ciphertext", Files.readString(target));
        FileUtil.deleteQuietly(target);
        FileUtil.deleteQuietly(target);
        assertTrue(Files.notExists(target));
    }
}
