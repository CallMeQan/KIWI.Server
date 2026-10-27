package com.kiwi.server.service;

import java.nio.file.Path;

/**
 * A stored blob that is ready to stream. The DAO call has already finished, so
 * no database connection is held while the response is written.
 */
public record FileDownload(long fileId, Path path, long size) {
}
