-- KIWI Server — expected_flow rebuild, version 2
--
-- DESTRUCTIVE DEV MIGRATION. Key material and message identity are rebuilt
-- below, so every old account is unusable. Truncate all user-owned data first;
-- CASCADE clears profiles, conversations, members, sessions, invites, and the
-- old key_bundles/messages rows. Users must register again.
-- ============================================================

TRUNCATE TABLE users RESTART IDENTITY CASCADE;

-- 1. CONVERSATIONS: group epoch, initialized to 0 for every group.
ALTER TABLE conversations ADD COLUMN epoch BIGINT NOT NULL DEFAULT 0;
ALTER TABLE conversations ADD CONSTRAINT ck_conversations_epoch_nonneg CHECK (epoch >= 0);

-- 2. KEY_BUNDLES: exactly two public keys from the expected flow.
DROP TABLE key_bundles;
CREATE TABLE key_bundles
(
    user_id                    BIGINT PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    encryption_public_key      TEXT        NOT NULL,
    identity_signing_public_key TEXT       NOT NULL,
    updated_at                 TIMESTAMPTZ NOT NULL DEFAULT now()
);

COMMENT ON TABLE key_bundles IS 'Two opaque public keys per user: RSA-OAEP encryption key and RSA-PSS identity signing key. Re-upload via UPSERT. Private keys never reach the server.';
COMMENT ON COLUMN key_bundles.encryption_public_key       IS 'Opaque client public encryption key (RSA-OAEP SHA-256 on the client).';
COMMENT ON COLUMN key_bundles.identity_signing_public_key IS 'Opaque client public identity signing key (RSA-PSS SHA-256 on the client).';

-- 3. CONVERSATION_MEMBERS: the server-side delivery cursor is retired.
-- Clients own the sync cursor; history_floor_msg_id remains as pre-join guard.
ALTER TABLE conversation_members DROP COLUMN last_delivered_msg_id;

-- 4. MESSAGES: attributed, recipient-routed, epoch-stamped.
DROP TABLE messages;
CREATE TABLE messages
(
    message_id      BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    conversation_id BIGINT      NOT NULL REFERENCES conversations (conversation_id) ON DELETE CASCADE,
    sender_id       BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    recipient_id    BIGINT      REFERENCES users (id) ON DELETE CASCADE,
    epoch           BIGINT,
    ciphertext      TEXT        NOT NULL,
    iv              VARCHAR(64) NOT NULL,
    msg_type        VARCHAR(20) NOT NULL,
    client_msg_id   VARCHAR(64) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_messages_type CHECK (msg_type IN ('TEXT', 'SENDER_KEY', 'FILE_KEY')),
    CONSTRAINT ck_messages_client_msg_id_len CHECK (char_length(client_msg_id) BETWEEN 1 AND 64),
    CONSTRAINT ck_messages_epoch_nonneg CHECK (epoch IS NULL OR epoch >= 0),
    CONSTRAINT ck_messages_sender_key_recipient CHECK (
        (msg_type = 'SENDER_KEY' AND recipient_id IS NOT NULL)
            OR (msg_type <> 'SENDER_KEY' AND recipient_id IS NULL)
        )
);

CREATE UNIQUE INDEX ux_messages_dedup ON messages
    (conversation_id, sender_id, COALESCE(recipient_id, 0), client_msg_id);
CREATE INDEX idx_messages_conv_id ON messages (conversation_id, message_id);
CREATE INDEX idx_messages_sync ON messages (message_id) WHERE recipient_id IS NULL;

COMMENT ON TABLE messages IS 'Encrypted messages. sender_id is server-derived from the authenticated session; recipient_id marks a SENDER_KEY package addressed to one member. No column here is decrypted or interpreted.';
COMMENT ON COLUMN messages.epoch IS 'Client-supplied group epoch for group messages; NULL for DIRECT. Server accepts epoch <= conversations.epoch.';
COMMENT ON COLUMN messages.recipient_id IS 'Non-NULL only for SENDER_KEY packages; delivery and sync are filtered to this user.';
