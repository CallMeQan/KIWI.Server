package com.kiwi.server.util;

import com.kiwi.server.exception.PayloadTooLargeException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.logging.Logger;

/**
 * Safe filesystem helpers for opaque file blobs.
 */
public final class FileUtil {
    private static final Logger logger = Logger.getLogger(FileUtil.class.getName());
    private static final int BUFFER_SIZE = 64 * 1024;

    private FileUtil() {
    }

    /**
     * Resolves a stored relative path under {@code root} and rejects absolute
     * paths, {@code ..} traversal, root escapes, and symlinked entries.
     *
     * @throws IllegalArgumentException when the path is unsafe
     */
    public static Path resolveUnderRoot(Path root, String relativePath) {
        if (root == null || relativePath == null || relativePath.isBlank()) {
            throw new IllegalArgumentException("Storage path is required");
        }

        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path relative = Path.of(relativePath);
        if (relative.isAbsolute()) {
            throw new IllegalArgumentException("Absolute storage paths are not allowed");
        }
        for (Path segment : relative) {
            if ("..".equals(segment.toString())) {
                throw new IllegalArgumentException("Traversal is not allowed");
            }
        }

        Path resolved = normalizedRoot.resolve(relative).normalize();
        if (resolved.equals(normalizedRoot) || !resolved.startsWith(normalizedRoot)) {
            throw new IllegalArgumentException("Storage path escapes the upload root");
        }

        Path current = normalizedRoot;
        for (Path segment : normalizedRoot.relativize(resolved)) {
            current = current.resolve(segment);
            if (Files.isSymbolicLink(current)) {
                throw new IllegalArgumentException("Symbolic links are not allowed");
            }
        }
        return resolved;
    }

    public static Path createTempFile(Path filesDir) throws IOException {
        return Files.createTempFile(filesDir, "upload-", ".tmp");
    }

    /**
     * Moves the temp file to its final name. The fallback only runs on
     * filesystems that cannot do an atomic move; the target name is unique, so
     * a non-atomic move cannot overwrite another upload.
     */
    public static void moveAtomically(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, target);
        }
    }

    public static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            logger.warning("Could not delete a temporary or compensated file");
        }
    }

    /**
     * Copies bytes without inspecting them.
     *
     * @return the number of bytes copied
     * @throws PayloadTooLargeException when the stream exceeds {@code maxBytes}
     */
    public static long streamWithLimit(InputStream in, OutputStream out, long maxBytes)
            throws IOException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }

        byte[] buffer = new byte[BUFFER_SIZE];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                logger.fine("File stream exceeded limit bytes=" + total
                        + " max=" + maxBytes);
                throw new PayloadTooLargeException("File is too large");
            }
            out.write(buffer, 0, read);
        }
        logger.fine("File stream copied bytes=" + total);
        return total;
    }
}
