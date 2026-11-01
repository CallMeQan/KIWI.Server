-- KIWI Server — PostgreSQL schema, version 1 (baseline)
--
-- This file is the single source of truth for the database.
-- Apply it with the migration tool:
--
--   .\gradlew.bat migrate
--
-- or run the migrator directly:
--
--   java -cp <classpath> com.kiwi.server.config.SchemaMigrator
--
-- Migration rules:
--   1. Never edit a file that has already been applied; add V2__*.sql instead.
--      The migrator stores a SHA-256 checksum and refuses to run on drift.
--   2. Files are applied in numeric order, each in its own transaction.
--   3. PostgreSQL DDL is transactional, so a failed migration rolls back whole.
--
-- Design principle: the server is a BLIND RELAY.
-- Every column that carries user content (message ciphertext, group metadata,
-- pre-key material, the path to a file blob) is treated as OPAQUE. The server
-- never parses, decodes, or interprets these columns.
--
-- Message delivery state is tracked PER MEMBER via a cursor on
-- conversation_members — NOT via a global flag on the message row. That is what
-- makes group chats work when members join and leave at different times.
--
-- MVP scope: one active installation per user (no multi-device). The auth layer
-- revokes the previous session when a user logs in from a new installation.
--
-- PostgreSQL 18
-- ============================================================


-- 1. USERS
CREATE TABLE users
(
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username      VARCHAR(100)              NOT NULL,
    password_hash VARCHAR(256)              NOT NULL,
    created_at    TIMESTAMPTZ DEFAULT now() NOT NULL,
    deleted_at    TIMESTAMPTZ,
    CONSTRAINT uk_users_username UNIQUE (username),
    CONSTRAINT ck_users_username_len CHECK (char_length(username) BETWEEN 3 AND 100)
);

COMMENT
ON TABLE  users IS 'User accounts. password_hash is BCrypt output — never logged or serialized.';
COMMENT
ON COLUMN users.id            IS 'Primary key, auto-generated.';
COMMENT
ON COLUMN users.username      IS 'Unique login name, case-sensitive.';
COMMENT
ON COLUMN users.password_hash IS 'BCrypt hash (cost >= 12). Never returned to clients.';
COMMENT
ON COLUMN users.created_at    IS 'Account creation time (UTC).';
COMMENT
ON COLUMN users.deleted_at IS 'Soft-delete marker. Non-NULL = disabled. Accounts are never purged by the server in the MVP; a future maintenance job may hard-delete after a grace period. No FK chain from messages or file_attachments points at users, so history survives a hard delete, but the user''s key material (key_bundles) cascades away and their old sessions become unrecoverable.';

-- 2. PROFILES
CREATE TABLE profiles
(
    user_id        BIGINT PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    display_name   VARCHAR(100),
    avatar_blob_id BIGINT,
    updated_at     TIMESTAMPTZ DEFAULT now() NOT NULL
);

COMMENT
ON TABLE  profiles IS 'User profile data. Auto-created empty on registration.';
COMMENT
ON COLUMN profiles.user_id        IS 'FK to users.id. One profile per user.';
COMMENT
ON COLUMN profiles.display_name   IS 'Opaque to the server. May be client-encrypted.';
COMMENT
ON COLUMN profiles.avatar_blob_id IS 'Optional FK to file_attachments.file_id (avatar ciphertext). NOT enforced as a real FK — the server must not learn which file is an avatar.';

-- 3. KEY_BUNDLES
-- Public key material uploaded by each client.
-- The server stores this WITHOUT understanding it.
CREATE TABLE key_bundles
(
    user_id           BIGINT PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    identity_key      TEXT        NOT NULL,
    signed_pre_key    TEXT        NOT NULL,
    pre_key_signature TEXT        NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

COMMENT
ON TABLE  key_bundles IS 'Public pre-key bundle per user. Base64 strings; opaque to the server. Re-upload via UPSERT. There are no one-time pre-keys in this scope: X3DH uses the signed pre-key only.';
COMMENT
ON COLUMN key_bundles.user_id           IS '1:1 with users.id.';
COMMENT
ON COLUMN key_bundles.identity_key      IS 'Base64 public identity key.';
COMMENT
ON COLUMN key_bundles.signed_pre_key    IS 'Base64 public signed pre-key. Clients rotate this on a cadence (e.g. weekly) and retain old private SPKs locally for a grace window so in-flight messages still decrypt.';
COMMENT
ON COLUMN key_bundles.pre_key_signature IS 'Base64 signature over signed_pre_key, produced by the identity key on the client.';
COMMENT
ON COLUMN key_bundles.updated_at        IS 'Last bundle upload / SPK rotation time.';

-- 4. CONVERSATIONS
-- DIRECT (2 members) or GROUP (N members).
-- The server routes by membership, not by content.
CREATE TABLE conversations
(
    conversation_id  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    type             VARCHAR(10) NOT NULL,
    encrypted_meta   TEXT,
    direct_user_low  BIGINT,
    direct_user_high BIGINT,
    last_msg_id      BIGINT      NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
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
    CONSTRAINT fk_conversations_direct_low FOREIGN KEY (direct_user_low) REFERENCES users (id),
    CONSTRAINT fk_conversations_direct_high FOREIGN KEY (direct_user_high) REFERENCES users (id)
);

CREATE UNIQUE INDEX ux_conversations_direct_pair ON conversations (direct_user_low, direct_user_high) WHERE type = 'DIRECT';

COMMENT
ON TABLE  conversations IS 'Chat metadata. Routing only — no plaintext content. DIRECT dedup is enforced by the partial unique index above.';
COMMENT
ON COLUMN conversations.type             IS 'DIRECT or GROUP.';
COMMENT
ON COLUMN conversations.encrypted_meta IS 'Client-encrypted group metadata (name, member list, avatar, etc.). NULL for DIRECT. Clients must re-fetch and decrypt this on conversation open AND periodically (e.g. every 60s while a conversation is active), because membership removals are not surfaced as messages — a removed member''s ciphertext looks identical to a valid one at the server.';
COMMENT
ON COLUMN conversations.direct_user_low  IS 'For DIRECT: LEAST(a,b) of the two participant user_ids. NULL for GROUP.';
COMMENT
ON COLUMN conversations.direct_user_high IS 'For DIRECT: GREATEST(a,b). NULL for GROUP.';
COMMENT
ON COLUMN conversations.last_msg_id  IS 'Highest committed message_id. Advanced in the same transaction that inserts the message (after SELECT … FOR UPDATE on this row). Drives inbox recency sort and new-member cursor init.';

-- 5. CONVERSATION_MEMBERS
-- Routing table + per-member delivery cursor.
-- The cursor is the fix for the group sync problem:
-- each member tracks their own "last seen message" independently.
CREATE TABLE conversation_members
(
    conversation_id       BIGINT      NOT NULL REFERENCES conversations (conversation_id) ON DELETE CASCADE,
    user_id               BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    role                  VARCHAR(10) NOT NULL DEFAULT 'MEMBER',
    joined_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_delivered_msg_id BIGINT      NOT NULL DEFAULT 0,
    history_floor_msg_id  BIGINT      NOT NULL DEFAULT 0,
    last_read_at          TIMESTAMPTZ,
    CONSTRAINT pk_conversation_members PRIMARY KEY (conversation_id, user_id),
    CONSTRAINT ck_cm_role CHECK (role IN ('MEMBER', 'OWNER')),
    CONSTRAINT ck_cm_cursor_nonneg CHECK (last_delivered_msg_id >= 0),
    CONSTRAINT ck_cm_history_floor_nonneg CHECK (history_floor_msg_id >= 0)
);

COMMENT
ON TABLE  conversation_members IS 'Membership + per-member delivery state. One row per (conversation, user).';
COMMENT
ON COLUMN conversation_members.role                       IS 'OWNER or MEMBER. The server enforces owner-only group management: invite mint/revoke, metadata update, kick, and delete. Members can chat and leave.';
COMMENT
ON COLUMN conversation_members.joined_at                 IS 'Join timestamp. Informational only; the authoritative "don''t fetch history" mechanism is history_floor_msg_id and last_delivered_msg_id initialized at join time, not filtering on created_at.';
COMMENT
ON COLUMN conversation_members.last_delivered_msg_id IS 'Per-member sync cursor. Advanced by GET /api/messages/{convId} only after the response is written. NEVER shared across members. On join, initialize to conversations.last_msg_id in the same transaction as the INSERT — otherwise a new member would be handed the full history (and could not decrypt it anyway, since they lack the prior Sender Keys).';
COMMENT
ON COLUMN conversation_members.history_floor_msg_id  IS 'Lowest message_id this member may fetch. Set to conversations.last_msg_id when a member joins a GROUP, so pre-join ciphertext cannot be retrieved even with ?since=0. 0 for direct conversations and for the owner at group creation.';
COMMENT
ON COLUMN conversation_members.last_read_at              IS 'Reserved for client read receipts. Not written by the server in the MVP; there is no read-receipt endpoint.';

-- 6. MESSAGES
-- All content is OPAQUE ciphertext. Server never decrypts.
-- No "delivered" flag here — that lives on conversation_members
CREATE TABLE messages
(
    message_id      BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    conversation_id BIGINT      NOT NULL REFERENCES conversations (conversation_id) ON DELETE CASCADE,
    ciphertext      TEXT        NOT NULL,
    iv              VARCHAR(64) NOT NULL,
    msg_type        VARCHAR(20) NOT NULL,
    client_msg_id   VARCHAR(64) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_messages_type CHECK (msg_type IN ('TEXT', 'FILE_KEY', 'SENDER_KEY_DIST')),
    CONSTRAINT ck_messages_client_msg_id_len CHECK (char_length(client_msg_id) BETWEEN 1 AND 64)
);

-- Dedup on (conversation, client_msg_id): client generates UUIDv4, collision risk ~0.
CREATE UNIQUE INDEX ux_messages_dedup ON messages (conversation_id, client_msg_id);

COMMENT
ON TABLE  messages IS 'Encrypted messages. NO stored sender attribution: the server never stores or returns who sent what. Submission is authenticated, so the server transiently knows the submitter for membership and push; sender identity lives inside the ciphertext, encrypted to the recipients. Sealed sender remains out of scope.';
COMMENT
ON COLUMN messages.ciphertext    IS 'AES-GCM (or equivalent) ciphertext. Opaque.';
COMMENT
ON COLUMN messages.iv            IS 'Base64 initialization vector. Opaque.';
COMMENT
ON COLUMN messages.msg_type  IS 'TEXT | FILE_KEY | SENDER_KEY_DIST. Routing hint only. SYSTEM removed: server-generated events no longer exist (a new member announces themselves via their own SENDER_KEY_DIST, clients infer).';
COMMENT
ON COLUMN messages.client_msg_id IS 'Client-supplied UUIDv4. Enforces idempotency per conversation.';

-- 7. DELIVERY_TOKENS
CREATE TABLE delivery_tokens
(
    token_hash TEXT PRIMARY KEY, -- hex SHA-256 of the raw token; raw is never stored
    issued_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    used_at    TIMESTAMPTZ,
    CONSTRAINT ck_delivery_tokens_expiry CHECK (expires_at > issued_at),
    CONSTRAINT ck_delivery_tokens_hash_hex CHECK (token_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX idx_delivery_tokens_expiry ON delivery_tokens (expires_at) WHERE used_at IS NULL;

COMMENT
ON TABLE  delivery_tokens IS 'Opaque single-use bearer tokens. Each authorizes exactly one unauthenticated file upload (POST /api/files). NO user_id column — the token is unlinkable to its issuer. Sealed-sender message submission is out of scope. Rate-limit issuance in the app layer is a known gap; consume with UPDATE … RETURNING (never SELECT-then-UPDATE).';
COMMENT
ON COLUMN delivery_tokens.token_hash IS 'SHA-256 hex of the raw token handed to the client. Storing the hash means a DB leak does not yield usable tokens.';
COMMENT
ON COLUMN delivery_tokens.used_at    IS 'NULL until consumed. Concurrent submissions with the same token: only the first UPDATE … WHERE used_at IS NULL wins; the rest see zero rows and must be rejected.';

-- 8. FILE_ATTACHMENTS
-- Ciphertext metadata only. Blob bytes live on disk.
-- Deliberately NO FK from messages or conversations —
-- the file-to-chat link lives inside encrypted chat messages,
-- so the server cannot learn which chat a file belongs to.
CREATE TABLE file_attachments
(
    file_id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    storage_path       VARCHAR(512) NOT NULL,
    ciphertext_size    BIGINT       NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_downloaded_at TIMESTAMPTZ,
    CONSTRAINT ck_file_size_positive CHECK (ciphertext_size > 0),
    CONSTRAINT ck_file_size_max CHECK (ciphertext_size <= 26214400)
);

CREATE INDEX idx_files_orphan_candidate ON file_attachments (created_at) WHERE last_downloaded_at IS NULL;

COMMENT
ON TABLE  file_attachments IS 'Metadata for encrypted blobs. NO uploader attribution: uploads use delivery tokens, same as messages. The server never learns who uploaded a file — otherwise the (uploader, timestamp) + (message, timestamp) correlation defeats Sealed Sender.';
COMMENT
ON COLUMN file_attachments.last_downloaded_at IS 'Set on first successful download. Used by manual orphan review: files never downloaded within N days are candidates for deletion. There is no "my uploaded files" endpoint — without uploader_id there is nothing to list.';
-- Note: 26214400 = 25 * 1024 * 1024, matches the 413 threshold at POST /api/files.

-- 9. AUTH_SESSIONS
-- Server-side session state for JWT revocation.
-- The JWT carries session_id as its "sid" claim; the server checks this
-- row on every authenticated request. One active session per user.
CREATE TABLE auth_sessions
(
    session_id UUID PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT ck_auth_sessions_expiry CHECK (expires_at > created_at),
    CONSTRAINT ck_auth_sessions_revoked CHECK (
        revoked_at IS NULL OR revoked_at >= created_at
    )
);

-- One active session per user. Expired but unrevoked rows are revoked by the
-- next successful login before the new row is inserted.
CREATE UNIQUE INDEX ux_auth_sessions_one_active
    ON auth_sessions (user_id)
    WHERE revoked_at IS NULL;

CREATE INDEX idx_auth_sessions_expiry
    ON auth_sessions (expires_at)
    WHERE revoked_at IS NULL;

COMMENT
ON TABLE auth_sessions IS 'Opaque server-side session records. The raw JWT is never stored.';
COMMENT
ON COLUMN auth_sessions.session_id IS 'UUID generated by the server; also carried in the JWT sid claim.';
COMMENT
ON COLUMN auth_sessions.revoked_at IS 'Non-NULL means logged out or superseded by a newer login.';

-- 10. GROUP_INVITE_CODES
-- Short-code invite links for GROUP conversations.
-- Only the SHA-256 hash of the normalized code is stored.
CREATE TABLE group_invite_codes
(
    invite_id       BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    conversation_id BIGINT      NOT NULL REFERENCES conversations (conversation_id) ON DELETE CASCADE,
    code_hash       TEXT        NOT NULL,
    created_by      BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ NOT NULL,
    revoked_at      TIMESTAMPTZ,
    CONSTRAINT uk_group_invite_code_hash UNIQUE (code_hash),
    CONSTRAINT ck_group_invite_expiry CHECK (expires_at > created_at),
    CONSTRAINT ck_group_invite_revoked CHECK (
        revoked_at IS NULL OR revoked_at >= created_at
    ),
    CONSTRAINT ck_group_invite_hash_hex CHECK (code_hash ~ '^[0-9a-f]{64}$')
);

-- One active invite per group. Minting a new code revokes the old one first.
CREATE UNIQUE INDEX ux_group_invite_one_active
    ON group_invite_codes (conversation_id)
    WHERE revoked_at IS NULL;

CREATE INDEX idx_group_invite_conversation
    ON group_invite_codes (conversation_id);

COMMENT
ON TABLE group_invite_codes IS 'Hashed short-code invite links. Raw codes are never stored. A row is active when revoked_at IS NULL and expires_at > now().';
COMMENT
ON COLUMN group_invite_codes.code_hash IS 'Lowercase SHA-256 hex digest of the normalized code.';
COMMENT
ON COLUMN group_invite_codes.created_by IS 'Owner who minted the code. Owner-only is enforced by the service.';
COMMENT
ON COLUMN group_invite_codes.revoked_at IS 'Non-NULL means the owner revoked this code.';

-- ============================================================
-- OPERATIONAL CLEANUP (MANUAL IN THE MVP)
-- ============================================================
-- No scheduler ships in this build. These statements are safe to run
-- periodically by hand or from an external cron/scheduler.
--
-- 1. Expired delivery tokens:
--      DELETE FROM delivery_tokens
--       WHERE expires_at < now() - interval '7 days';
--    (the extra week is a grace period for debugging — used_at is
--    already recorded, so nothing here is needed for correctness)
--
-- 2. Orphaned files (uploaded but never downloaded after N days):
--      SELECT file_id, storage_path FROM file_attachments
--       WHERE last_downloaded_at IS NULL
--         AND created_at < now() - interval '14 days';
--    Review the rows, delete the blobs under KIWI_UPLOAD_DIR, then delete
--    the rows. Do NOT automate this blindly: "never downloaded" is only a
--    heuristic. A valid file whose message the recipient hasn't opened yet
--    would be selected. Blobs written before a crash have no row at all and
--    must be found by comparing files/ with storage_path values.
--
-- 3. Expired or revoked invite codes:
--      DELETE FROM group_invite_codes
--       WHERE expires_at < now() - interval '7 days'
--          OR (revoked_at IS NOT NULL AND revoked_at < now() - interval '7 days');
--
-- 4. Expired auth sessions (optional; they are already rejected per request):
--      DELETE FROM auth_sessions
--       WHERE expires_at < now() - interval '7 days';
--
-- 5. Soft-deleted users (optional; no purge job ships):
--      DELETE FROM users WHERE deleted_at < now() - interval '30 days';
-- ============================================================
-- INDEXES
-- ============================================================
-- (Defined here, once. Do not duplicate inline.)

-- "List my conversations" — the query that runs on every inbox open.
CREATE INDEX idx_cm_user ON conversation_members (user_id, conversation_id);

-- Cursor-based fetch:
--   SELECT * FROM messages
--    WHERE conversation_id = ? AND message_id > ?
--    ORDER BY message_id ASC
CREATE INDEX idx_messages_conv_id ON messages (conversation_id, message_id);
