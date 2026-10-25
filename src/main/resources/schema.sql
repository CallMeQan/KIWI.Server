-- KIWI Server — Oracle Database Schema
-- Design principle: the server is a BLIND RELAY.
--
-- Every column that carries user content (message ciphertext,
-- group metadata, pre-key material, file path to ciphertext)
-- is treated as an OPAQUE blob by the server. The server never
-- parses, decodes, or interprets these columns.
--
-- Message delivery state is tracked PER MEMBER via a cursor on
-- conversation_members — NOT via a global flag on the message
-- row. This is what makes group chats work correctly when
-- members come and go at different times.
-- ============================================================


-- 0. CLEAN RE-INSTALL (dev only — uncomment for fresh setup)
-- DROP TABLE file_attachments    CASCADE CONSTRAINTS;
-- DROP TABLE messages            CASCADE CONSTRAINTS;
-- DROP TABLE conversation_members CASCADE CONSTRAINTS;
-- DROP TABLE conversations       CASCADE CONSTRAINTS;
-- DROP TABLE key_bundles         CASCADE CONSTRAINTS;
-- DROP TABLE profiles            CASCADE CONSTRAINTS;
-- DROP TABLE users               CASCADE CONSTRAINTS;


-- 1. USERS
CREATE TABLE users (
                       user_id       NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                       username      VARCHAR2(50)  NOT NULL,
                       password_hash VARCHAR2(255) NOT NULL,
                       created_at    TIMESTAMP DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
                       CONSTRAINT uk_users_username  UNIQUE (username),
                       CONSTRAINT ck_users_username_len CHECK (LENGTH(username) BETWEEN 3 AND 50)
);

COMMENT ON TABLE  users               IS 'User accounts. password_hash is BCrypt output — never logged or serialized.';
COMMENT ON COLUMN users.user_id       IS 'Primary key, auto-generated.';
COMMENT ON COLUMN users.username      IS 'Unique login name, case-sensitive.';
COMMENT ON COLUMN users.password_hash IS 'BCrypt hash (cost >= 12). Never returned to clients.';
COMMENT ON COLUMN users.created_at    IS 'UTC timestamp, seconds/ms as needed by app.';


-- 2. PROFILES
CREATE TABLE profiles (
                          user_id        NUMBER         PRIMARY KEY
                              REFERENCES users(user_id) ON DELETE CASCADE,
                          display_name   VARCHAR2(100),
                          avatar_blob_id NUMBER,
                          updated_at     TIMESTAMP DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL
);

COMMENT ON TABLE  profiles               IS 'User profile data. Auto-created empty on registration.';
COMMENT ON COLUMN profiles.display_name  IS 'May be client-encrypted if the app prefers; server treats as opaque string.';
COMMENT ON COLUMN profiles.avatar_blob_id IS 'Optional FK to a file_attachments.file_id (avatar image ciphertext). No FK enforced — see file_attachments.';


-- 3. KEY_BUNDLES
-- Public key material uploaded by each client.
-- The server stores this WITHOUT understanding it.
CREATE TABLE key_bundles (
                             bundle_id         NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                             user_id           NUMBER NOT NULL,
                             identity_key      CLOB   NOT NULL,
                             signed_pre_key    CLOB   NOT NULL,
                             pre_key_signature CLOB   NOT NULL,
                             one_time_pre_keys CLOB   NOT NULL,
                             updated_at        TIMESTAMP DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
                             CONSTRAINT fk_key_bundles_user UNIQUE (user_id),
                             CONSTRAINT fk_key_bundles_user_fk FOREIGN KEY (user_id)
                                 REFERENCES users(user_id) ON DELETE CASCADE,
                             CONSTRAINT ck_key_bundles_otpk_json CHECK (one_time_pre_keys IS JSON)
);

COMMENT ON TABLE  key_bundles                   IS 'Public pre-key bundle per user. Base64 strings; opaque to server.';
COMMENT ON COLUMN key_bundles.identity_key      IS 'Base64 public identity key.';
COMMENT ON COLUMN key_bundles.signed_pre_key    IS 'Base64 public signed pre-key.';
COMMENT ON COLUMN key_bundles.pre_key_signature IS 'Base64 signature over signed_pre_key, produced by identity key on the client.';
COMMENT ON COLUMN key_bundles.one_time_pre_keys IS 'JSON array of {"keyId": number, "publicKey": "base64"}. Atomically consumed by senders via POST /api/keys/consume/{userId}.';

-- Note: identity of a user maps 1:1 to a row in key_bundles.
-- UNIQUE(user_id) enforces that. Re-upload replaces via UPSERT.


-- 4. CONVERSATIONS
-- DIRECT (2 members) or GROUP (N members).
-- The server routes by membership, not by content.
CREATE TABLE conversations (
                               conversation_id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                               type            VARCHAR2(10) NOT NULL,
                               encrypted_meta  CLOB,
                               created_at      TIMESTAMP DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
                               CONSTRAINT ck_conversations_type CHECK (type IN ('DIRECT','GROUP'))
);

COMMENT ON TABLE  conversations                IS 'Both 1:1 and group conversations. Routing metadata only — no plaintext content.';
COMMENT ON COLUMN conversations.type           IS 'DIRECT or GROUP.';
COMMENT ON COLUMN conversations.encrypted_meta IS 'Client-encrypted group metadata blob (name, avatar id, etc.). NULL for DIRECT. Opaque to server.';


-- 5. CONVERSATION_MEMBERS
-- Routing table + per-member delivery cursor.
-- The cursor is the fix for the group sync problem:
-- each member tracks their own "last seen message" independently.
CREATE TABLE conversation_members (
                                      conversation_id            NUMBER NOT NULL,
                                      user_id                    NUMBER NOT NULL,
                                      role                       VARCHAR2(10) DEFAULT 'MEMBER' NOT NULL,
                                      joined_at                  TIMESTAMP DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
                                      last_delivered_message_id  NUMBER DEFAULT 0 NOT NULL,
                                      last_read_at               TIMESTAMP,
                                      CONSTRAINT pk_conversation_members PRIMARY KEY (conversation_id, user_id),
                                      CONSTRAINT fk_cm_conversation FOREIGN KEY (conversation_id)
                                          REFERENCES conversations(conversation_id) ON DELETE CASCADE,
                                      CONSTRAINT fk_cm_user FOREIGN KEY (user_id)
                                          REFERENCES users(user_id) ON DELETE CASCADE,
                                      CONSTRAINT ck_cm_role CHECK (role IN ('MEMBER','OWNER')),
                                      CONSTRAINT ck_cm_cursor_nonneg CHECK (last_delivered_message_id >= 0)
);

COMMENT ON TABLE  conversation_members IS 'Membership + delivery state. One row per (user, conversation).';
COMMENT ON COLUMN conversation_members.role IS 'OWNER or MEMBER. Server does not enforce owner-only operations — clients do.';
COMMENT ON COLUMN conversation_members.joined_at IS 'Messages with created_at < joined_at are never returned to this member (cannot be decrypted anyway — no Sender Keys).';
COMMENT ON COLUMN conversation_members.last_delivered_message_id IS 'Per-member sync cursor. Advanced by GET /api/messages/{convId} with no ?since. NEVER shared between members.';
COMMENT ON COLUMN conversation_members.last_read_at IS 'Client-set read-receipt timestamp (nullable). Used for UI unread indicators; server does not enforce.';


-- 6. MESSAGES
-- All content is OPAQUE ciphertext. Server never decrypts.
-- No "delivered" flag here — that lives on conversation_members
CREATE TABLE messages (
                          message_id      NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                          conversation_id NUMBER NOT NULL,
                          sender_id       NUMBER NOT NULL,
                          ciphertext      CLOB   NOT NULL,
                          iv              VARCHAR2(64) NOT NULL,
                          message_type    VARCHAR2(30) NOT NULL,
                          client_msg_id   VARCHAR2(64) NOT NULL,
                          created_at      TIMESTAMP DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
                          CONSTRAINT fk_messages_conversation FOREIGN KEY (conversation_id)
                              REFERENCES conversations(conversation_id) ON DELETE CASCADE,
                          CONSTRAINT fk_messages_sender FOREIGN KEY (sender_id)
                              REFERENCES users(user_id),
                          CONSTRAINT ck_messages_type CHECK (message_type IN ('TEXT','FILE_KEY','SENDER_KEY_DIST','SYSTEM')),
                          CONSTRAINT ck_messages_client_msg_id_len CHECK (LENGTH(client_msg_id) BETWEEN 1 AND 64)
);

COMMENT ON TABLE  messages               IS 'Encrypted messages. ciphertext is a Base64 blob that the server never inspects.';
COMMENT ON COLUMN messages.ciphertext    IS 'AES-GCM (or equivalent) ciphertext. Opaque.';
COMMENT ON COLUMN messages.iv            IS 'Base64 initialization vector. Opaque.';
COMMENT ON COLUMN messages.message_type  IS 'TEXT | FILE_KEY | SENDER_KEY_DIST | SYSTEM. Routing hint only — server does not interpret.';
COMMENT ON COLUMN messages.client_msg_id IS 'Client-supplied UUID for idempotency. Sender retries with the same client_msg_id are deduplicated by the server.';


-- 7. FILE_ATTACHMENTS
-- Ciphertext metadata only. Blob bytes live on disk.
-- Deliberately NO FK from messages or conversations —
-- the file-to-chat link lives inside encrypted chat messages,
-- so the server cannot learn which chat a file belongs to.
CREATE TABLE file_attachments (
                                  file_id         NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                                  uploader_id     NUMBER NOT NULL,
                                  storage_path    VARCHAR2(512) NOT NULL,
                                  ciphertext_size NUMBER NOT NULL,
                                  created_at      TIMESTAMP DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
                                  CONSTRAINT fk_file_uploader FOREIGN KEY (uploader_id)
                                      REFERENCES users(user_id),
                                  CONSTRAINT ck_file_size_positive CHECK (ciphertext_size > 0),
                                  CONSTRAINT ck_file_size_max      CHECK (ciphertext_size <= 26214400)  -- 25 MB
);

COMMENT ON TABLE  file_attachments               IS 'Metadata for encrypted file blobs. Bytes live on filesystem (KIWI_UPLOAD_DIR).';
COMMENT ON COLUMN file_attachments.storage_path  IS 'Server-internal path (e.g. /uploads/8c3f...-uuid.bin). Never returned to clients.';
COMMENT ON COLUMN file_attachments.ciphertext_size IS 'Size of the encrypted blob in bytes (not the original file).';
-- Note: 26214400 = 25 * 1024 * 1024, matches the 413 threshold at POST /api/files.


-- ============================================================
-- INDEXES
-- ============================================================
-- Users: single-column UNIQUE already created inline.

-- Look up all conversations a user is a member of.
CREATE INDEX idx_cm_user ON conversation_members (user_id, conversation_id);

-- Cursor-based message fetch:
--   SELECT * FROM messages
--    WHERE conversation_id = ? AND message_id > ?
--    ORDER BY message_id ASC
CREATE INDEX idx_messages_conv_id ON messages (conversation_id, message_id);

-- Idempotency: retrying the same client_msg_id never duplicates.
CREATE UNIQUE INDEX ux_messages_dedup
    ON messages (conversation_id, sender_id, client_msg_id);

-- Optional: "my uploaded files" listing (post-MVP convenience).
CREATE INDEX idx_files_uploader ON file_attachments (uploader_id, created_at DESC);


-- ============================================================
-- VERIFICATION (optional — run manually after install)
-- ============================================================
-- SELECT table_name, num_rows FROM user_tables ORDER BY table_name;
-- SELECT index_name, table_name FROM user_indexes ORDER BY table_name;
--
-- Expected tables:  USERS, PROFILES, KEY_BUNDLES,
--                   CONVERSATIONS, CONVERSATION_MEMBERS,
--                   MESSAGES, FILE_ATTACHMENTS
-- ============================================================