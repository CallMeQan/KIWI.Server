package com.kiwi.server;

import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ExpectedFlowSchemaTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private Database database;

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
        database = new Database(AppConfig.of(0, url, user, password, JWT_SECRET,
                Path.of("."), 1440));
    }

    @Test
    void messagesAreAttributedAndCarryEpochAndRecipient() {
        Set<String> columns = columnsOf("messages");
        assertTrue(columns.contains("sender_id"), "messages.sender_id");
        assertTrue(columns.contains("recipient_id"), "messages.recipient_id");
        assertTrue(columns.contains("epoch"), "messages.epoch");
    }

    @Test
    void conversationsCarryEpoch() {
        assertTrue(columnsOf("conversations").contains("epoch"), "conversations.epoch");
    }

    @Test
    void conversationMembersNoLongerCarryTheServerCursor() {
        assertFalse(columnsOf("conversation_members").contains("last_delivered_msg_id"),
                "conversation_members.last_delivered_msg_id must be dropped");
    }

    @Test
    void groupInviteCodesAreRestoredWithOneActiveIndex() {
        Set<String> columns = columnsOf("group_invite_codes");
        assertEquals(Set.of("invite_id", "conversation_id", "code_hash", "created_by",
                "created_at", "expires_at", "revoked_at"), columns);
        assertTrue(indexNamesOf("group_invite_codes")
                .contains("ux_group_invite_one_active"));
    }

    @Test
    void keyBundlesCarryTheTwoExpectedFlowKeys() {
        Set<String> columns = columnsOf("key_bundles");
        assertTrue(columns.contains("encryption_public_key"),
                "key_bundles.encryption_public_key");
        assertTrue(columns.contains("identity_signing_public_key"),
                "key_bundles.identity_signing_public_key");
    }

    private Set<String> columnsOf(String table) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT column_name FROM information_schema.columns "
                            + "WHERE table_schema = current_schema() AND table_name = ?")) {
                statement.setString(1, table);
                try (ResultSet rows = statement.executeQuery()) {
                    Set<String> columns = new HashSet<>();
                    while (rows.next()) {
                        columns.add(rows.getString(1));
                    }
                    return columns;
                }
            }
        });
    }

    private Set<String> indexNamesOf(String table) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT indexname FROM pg_indexes "
                            + "WHERE schemaname = current_schema() AND tablename = ?")) {
                statement.setString(1, table);
                try (ResultSet rows = statement.executeQuery()) {
                    Set<String> indexes = new HashSet<>();
                    while (rows.next()) {
                        indexes.add(rows.getString(1));
                    }
                    return indexes;
                }
            }
        });
    }
}
