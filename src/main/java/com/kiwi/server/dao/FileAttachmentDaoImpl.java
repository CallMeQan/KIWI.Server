package com.kiwi.server.dao;

import com.kiwi.server.config.Database;
import com.kiwi.server.model.FileAttachment;
import com.kiwi.server.util.JdbcUtil;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;

public final class FileAttachmentDaoImpl implements FileAttachmentDao {
    private static final String INSERT_SQL =
            "INSERT INTO file_attachments (storage_path, ciphertext_size) "
                    + "VALUES (?, ?) "
                    + "RETURNING file_id, created_at";
    private static final String FIND_BY_ID_SQL =
            "SELECT file_id, storage_path, ciphertext_size, created_at, "
                    + "last_downloaded_at "
                    + "FROM file_attachments WHERE file_id = ?";
    private static final String MARK_DOWNLOADED_SQL =
            "UPDATE file_attachments SET last_downloaded_at = now() "
                    + "WHERE file_id = ? AND last_downloaded_at IS NULL";
    private static final String DELETE_BY_ID_SQL =
            "DELETE FROM file_attachments WHERE file_id = ?";

    private final Database database;

    public FileAttachmentDaoImpl(Database database) {
        this.database = database;
    }

    @Override
    public FileAttachment insert(FileAttachment attachment) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(INSERT_SQL)) {
                statement.setString(1, attachment.getStoragePath());
                statement.setLong(2, attachment.getCiphertextSize());
                return readInserted(statement, attachment);
            }
        });
    }

    @Override
    public Optional<FileAttachment> findById(long fileId) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(FIND_BY_ID_SQL)) {
                statement.setLong(1, fileId);
                return findOne(statement);
            }
        });
    }

    @Override
    public boolean markDownloaded(long fileId) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(MARK_DOWNLOADED_SQL)) {
                statement.setLong(1, fileId);
                return statement.executeUpdate() == 1;
            }
        });
    }

    @Override
    public boolean deleteById(long fileId) {
        return database.withConnection(conn -> {
            try (PreparedStatement statement = conn.prepareStatement(DELETE_BY_ID_SQL)) {
                statement.setLong(1, fileId);
                return statement.executeUpdate() == 1;
            }
        });
    }

    private static FileAttachment readInserted(PreparedStatement statement,
                                               FileAttachment attachment)
            throws SQLException {
        try (ResultSet resultSet = statement.executeQuery()) {
            if (!resultSet.next()) {
                throw new SQLException("File attachment insert did not return a row");
            }
            attachment.setFileId(resultSet.getLong("file_id"));
            attachment.setCreatedAt(JdbcUtil.toInstant(
                    resultSet.getObject("created_at", OffsetDateTime.class)));
            return attachment;
        }
    }

    private static Optional<FileAttachment> findOne(PreparedStatement statement)
            throws SQLException {
        try (ResultSet resultSet = statement.executeQuery()) {
            return resultSet.next()
                    ? Optional.of(mapAttachment(resultSet))
                    : Optional.empty();
        }
    }

    private static FileAttachment mapAttachment(ResultSet resultSet) throws SQLException {
        FileAttachment attachment = new FileAttachment();
        attachment.setFileId(resultSet.getLong("file_id"));
        attachment.setStoragePath(resultSet.getString("storage_path"));
        attachment.setCiphertextSize(resultSet.getLong("ciphertext_size"));
        attachment.setCreatedAt(JdbcUtil.toInstant(
                resultSet.getObject("created_at", OffsetDateTime.class)));
        attachment.setLastDownloadedAt(JdbcUtil.toInstant(
                resultSet.getObject("last_downloaded_at", OffsetDateTime.class)));
        return attachment;
    }
}
