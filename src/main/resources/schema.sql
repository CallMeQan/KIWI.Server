CREATE TABLE IF NOT EXISTS users (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username VARCHAR(100) NOT NULL,
    password_hash VARCHAR(256) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uk_users_username UNIQUE (username),
    CONSTRAINT ck_users_username_len CHECK (char_length(username) BETWEEN 3 AND 100)
);

CREATE TABLE IF NOT EXISTS profiles (
    user_id BIGINT PRIMARY KEY,
    display_name VARCHAR(100),
    avatar_blob_id BIGINT,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT profiles_user_id_fkey FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS auth_sessions (
    session_id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT auth_sessions_user_id_fkey FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_auth_sessions_expiry CHECK (expires_at > created_at),
    CONSTRAINT ck_auth_sessions_revoked CHECK (
        revoked_at IS NULL OR revoked_at >= created_at
    )
);

CREATE TABLE IF NOT EXISTS key_bundles (
    user_id BIGINT PRIMARY KEY,
    encryption_public_key TEXT NOT NULL,
    identity_signing_public_key TEXT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT key_bundles_user_id_fkey FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS conversations (
    conversation_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    type VARCHAR(10) NOT NULL,
    encrypted_meta TEXT,
    direct_user_low BIGINT,
    direct_user_high BIGINT,
    last_msg_id BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    epoch BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_conversations_type CHECK (type IN ('DIRECT', 'GROUP')),
    CONSTRAINT ck_conversations_direct_pair CHECK (
        (type = 'DIRECT'
            AND direct_user_low IS NOT NULL
            AND direct_user_high IS NOT NULL
            AND direct_user_low < direct_user_high)
        OR
        (type = 'GROUP'
            AND direct_user_low IS NULL
            AND direct_user_high IS NULL)
    ),
    CONSTRAINT ck_conversations_epoch_nonneg CHECK (epoch >= 0),
    CONSTRAINT fk_conversations_direct_low FOREIGN KEY (direct_user_low)
        REFERENCES users (id),
    CONSTRAINT fk_conversations_direct_high FOREIGN KEY (direct_user_high)
        REFERENCES users (id)
);

CREATE TABLE IF NOT EXISTS conversation_members (
    conversation_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    role VARCHAR(10) NOT NULL DEFAULT 'MEMBER',
    joined_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    history_floor_msg_id BIGINT NOT NULL DEFAULT 0,
    last_read_at TIMESTAMPTZ,
    CONSTRAINT pk_conversation_members PRIMARY KEY (conversation_id, user_id),
    CONSTRAINT conversation_members_conversation_id_fkey FOREIGN KEY (conversation_id)
        REFERENCES conversations (conversation_id) ON DELETE CASCADE,
    CONSTRAINT conversation_members_user_id_fkey FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_cm_role CHECK (role IN ('MEMBER', 'OWNER')),
    CONSTRAINT ck_cm_history_floor_nonneg CHECK (history_floor_msg_id >= 0)
);

CREATE TABLE IF NOT EXISTS messages (
    message_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    conversation_id BIGINT NOT NULL,
    sender_id BIGINT NOT NULL,
    recipient_id BIGINT,
    epoch BIGINT,
    ciphertext TEXT NOT NULL,
    iv VARCHAR(64) NOT NULL,
    msg_type VARCHAR(20) NOT NULL,
    client_msg_id VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT messages_conversation_id_fkey FOREIGN KEY (conversation_id)
        REFERENCES conversations (conversation_id) ON DELETE CASCADE,
    CONSTRAINT messages_sender_id_fkey FOREIGN KEY (sender_id)
        REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT messages_recipient_id_fkey FOREIGN KEY (recipient_id)
        REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_messages_type CHECK (msg_type IN ('TEXT', 'SENDER_KEY', 'FILE_KEY')),
    CONSTRAINT ck_messages_sender_key_recipient CHECK (
        (msg_type = 'SENDER_KEY' AND recipient_id IS NOT NULL)
        OR (msg_type <> 'SENDER_KEY' AND recipient_id IS NULL)
    ),
    CONSTRAINT ck_messages_epoch_nonneg CHECK (epoch IS NULL OR epoch >= 0),
    CONSTRAINT ck_messages_client_msg_id_len CHECK (
        char_length(client_msg_id) BETWEEN 1 AND 64
    )
);

CREATE TABLE IF NOT EXISTS group_invite_codes (
    invite_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    conversation_id BIGINT NOT NULL,
    code_hash TEXT NOT NULL,
    created_by BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT group_invite_codes_conversation_id_fkey FOREIGN KEY (conversation_id)
        REFERENCES conversations (conversation_id) ON DELETE CASCADE,
    CONSTRAINT group_invite_codes_created_by_fkey FOREIGN KEY (created_by)
        REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT uk_group_invite_code_hash UNIQUE (code_hash),
    CONSTRAINT ck_group_invite_expiry CHECK (expires_at > created_at),
    CONSTRAINT ck_group_invite_revoked CHECK (
        revoked_at IS NULL OR revoked_at >= created_at
    ),
    CONSTRAINT ck_group_invite_hash_hex CHECK (code_hash ~ '^[0-9a-f]{64}$')
);

CREATE TABLE IF NOT EXISTS delivery_tokens (
    token_hash TEXT PRIMARY KEY,
    issued_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ,
    CONSTRAINT ck_delivery_tokens_expiry CHECK (expires_at > issued_at),
    CONSTRAINT ck_delivery_tokens_hash_hex CHECK (token_hash ~ '^[0-9a-f]{64}$')
);

CREATE TABLE IF NOT EXISTS file_attachments (
    file_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    storage_path VARCHAR(512) NOT NULL,
    ciphertext_size BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_downloaded_at TIMESTAMPTZ,
    CONSTRAINT ck_file_size_positive CHECK (ciphertext_size > 0),
    CONSTRAINT ck_file_size_max CHECK (ciphertext_size <= 26214400)
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_auth_sessions_one_active
    ON auth_sessions (user_id)
    WHERE revoked_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_auth_sessions_expiry
    ON auth_sessions (expires_at)
    WHERE revoked_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_cm_user
    ON conversation_members (user_id, conversation_id);

CREATE UNIQUE INDEX IF NOT EXISTS ux_conversations_direct_pair
    ON conversations (direct_user_low, direct_user_high)
    WHERE type = 'DIRECT';

CREATE INDEX IF NOT EXISTS idx_messages_conv_id
    ON messages (conversation_id, message_id);

CREATE INDEX IF NOT EXISTS idx_messages_sync
    ON messages (message_id)
    WHERE recipient_id IS NULL;

CREATE UNIQUE INDEX IF NOT EXISTS ux_messages_dedup
    ON messages (conversation_id, sender_id, COALESCE(recipient_id, 0), client_msg_id);

CREATE INDEX IF NOT EXISTS idx_group_invite_conversation
    ON group_invite_codes (conversation_id);

CREATE UNIQUE INDEX IF NOT EXISTS ux_group_invite_one_active
    ON group_invite_codes (conversation_id)
    WHERE revoked_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_delivery_tokens_expiry
    ON delivery_tokens (expires_at)
    WHERE used_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_files_orphan_candidate
    ON file_attachments (created_at)
    WHERE last_downloaded_at IS NULL;