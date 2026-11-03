-- KIWI Server — restore group invite codes, version 4
--
-- V3 removed invite-based membership. This migration restores it after the
-- expected-flow rebuild: owner-issued, hashed, unlimited-use codes.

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

CREATE UNIQUE INDEX ux_group_invite_one_active
    ON group_invite_codes (conversation_id)
    WHERE revoked_at IS NULL;

CREATE INDEX idx_group_invite_conversation
    ON group_invite_codes (conversation_id);

COMMENT ON TABLE group_invite_codes IS
    'Hashed short-code group invites. Raw codes are never stored. A row is active when revoked_at IS NULL and expires_at > now().';
COMMENT ON COLUMN group_invite_codes.code_hash IS
    'Lowercase SHA-256 hex digest of the normalized code.';
COMMENT ON COLUMN group_invite_codes.created_by IS
    'Owner who minted the code; owner-only is enforced by the service.';
