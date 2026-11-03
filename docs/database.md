# Database

KIWI uses PostgreSQL with plain JDBC. There is no ORM. SQL lives in DAO
implementations and schema changes live in `db/migration`.

## Schema after all migrations

`V2__expected_flow.sql` is the current shape for keys, messages, members, and
epochs. `V4__restore_group_invites.sql` restores invite codes. `V1` remains the
baseline; its comments describe an older sealed-sender design and are superseded
by `V2`.

### `users`

Account identity and password hash.

- `id` identity primary key.
- `username` unique, 3-100 characters.
- `password_hash` BCrypt output. Never serialized or logged.
- `created_at`, `deleted_at` (soft delete).

### `profiles`

One row per user, created empty at registration.

- `user_id` primary key and cascading FK to `users`.
- `display_name` optional, opaque to the server.
- `avatar_blob_id` optional file ID; deliberately not a real FK.
- `updated_at`.

### `key_bundles`

Exactly two opaque public keys per user.

- `user_id` primary key and cascading FK.
- `encryption_public_key` (client RSA-OAEP key material).
- `identity_signing_public_key` (client RSA-PSS key material).
- `updated_at`.

The server never parses, verifies, normalizes, or logs key values.

### `conversations`

Routing metadata for direct and group chats.

- `conversation_id` identity primary key.
- `type` `DIRECT` or `GROUP`.
- `encrypted_meta` opaque group metadata; null for direct conversations.
- `direct_user_low`, `direct_user_high` the ordered participant pair.
- `last_msg_id` highest committed message ID.
- `epoch` non-negative group membership epoch, default `0`.
- `created_at`.

A partial unique index on `(direct_user_low, direct_user_high)` for `DIRECT`
makes direct creation race-safe and idempotent.

### `conversation_members`

Membership and per-member history boundary.

- Primary key `(conversation_id, user_id)`.
- `role` `OWNER` or `MEMBER`.
- `joined_at`.
- `history_floor_msg_id` lowest message the member may read.
- `last_read_at` reserved; not written by the server.

The retired `last_delivered_msg_id` column no longer exists; clients own the
sync cursor.

### `group_invite_codes`

Hashed owner-issued group invite codes.

- `invite_id` identity primary key.
- `conversation_id` cascading FK to the group.
- `code_hash` unique lowercase SHA-256 hex; the raw code is never stored.
- `created_by` owner who minted it.
- `created_at`, `expires_at`, `revoked_at`.
- Expiry must be after creation; revocation cannot predate creation.

A partial unique index on `(conversation_id) WHERE revoked_at IS NULL` enforces
one active row per group. A row is usable only while `revoked_at IS NULL` and
`expires_at > now()`. Mint revokes the previous row before inserting.

### `messages`

Opaque message rows.

- `message_id` identity primary key; also exposed as `sequence`.
- `conversation_id` cascading FK.
- `sender_id` server-derived FK to the authenticated sender.
- `recipient_id` nullable; non-null only for `SENDER_KEY`.
- `epoch` nullable; required for group messages, null for direct.
- `ciphertext` opaque text.
- `iv` opaque text, at most 64 characters.
- `msg_type` `TEXT`, `FILE_KEY`, or `SENDER_KEY`.
- `client_msg_id` 1-64 characters.
- `created_at`.

Constraints:

- `SENDER_KEY` must have a recipient; other types must not.
- Epoch is null or non-negative.
- Unique dedup key:
  `(conversation_id, sender_id, COALESCE(recipient_id, 0), client_msg_id)`.
- Indexes for conversation history and global sync.

### `delivery_tokens`

Single-use file-upload tokens.

- `token_hash` primary key, lowercase SHA-256 hex of the raw token.
- `issued_at`, `expires_at`, `used_at`.
- Expiry must be after issue time.
- Consume is atomic; only the first use succeeds.
- No user ID, so tokens are unlinkable to an uploader.

### `file_attachments`

Metadata for encrypted blobs stored under `KIWI_UPLOAD_DIR/files`.

- `file_id` identity primary key.
- `storage_path` relative path.
- `ciphertext_size` positive, at most 25 MiB.
- `created_at`, `last_downloaded_at`.

There is no uploader attribution and no FK from messages to files. The
file-to-conversation link stays inside encrypted message content.

### `auth_sessions`

Server-side session records backing JWT revocation.

- `session_id` UUID primary key.
- `user_id` cascading FK.
- `created_at`, `expires_at`, `revoked_at`.
- Partial unique index enforces one active session per user.

The raw JWT is never stored. The JWT `sid` claim points at this row.

## Migration runner

`SchemaMigrator` applies files named `V<number>__<description>.sql` from
`db/migration` in numeric order.

Behavior:

- Each file runs in its own transaction.
- Applied versions and SHA-256 checksums are stored in `schema_migrations`.
- Editing an applied file is refused because the checksum changes.
- A database created by the old hand-applied schema can be baselined so `V1` is
  recorded without re-running.
- Migrations are forward-only; there are no down migrations.

Commands:

```powershell
.\gradlew.bat migrate
.\gradlew.bat migrate --args="--baseline"
```

Direct invocation:

```text
java -cp <classpath> com.kiwi.server.config.SchemaMigrator [--baseline] [--dir PATH]
```

## Migration history

| Version | Purpose |
|---|---|
| `V1__initial_schema.sql` | Baseline schema. Historical comments describe the earlier sealed-sender design. |
| `V2__expected_flow.sql` | Destructive dev reset. Adds conversation epochs, two-key bundles, attributed and recipient-routed messages, and drops the old delivery cursor. |
| `V3__remove_group_invites.sql` | Drops the old `group_invite_codes` table. |
| `V4__restore_group_invites.sql` | Recreates `group_invite_codes` for owner-issued, epoch-aware invite joins. |

**`V2` truncates `users` with `CASCADE`.** All user-owned data is erased:
accounts, profiles, conversations, members, sessions, messages, and key bundles.
Existing users must register again. This is intentional for the course project.

## Transactions and concurrency

- `Database.inTransaction` gives services an explicit transaction boundary.
- Sending locks the conversation row before checking membership and epoch.
- Direct creation locks both users, then relies on the unique pair index.
- Adding a member checks the insert result before bumping the epoch, so a
  concurrent double-add bumps once and the loser receives `409`.
- Mint, revoke, join, and kick lock the conversation row before touching invite
  or membership state. Join re-checks the code after the lock so a concurrent
  revoke cannot be missed.
- Delivery-token consumption uses a single conditional update, not
  select-then-update.

## Cleanup

No cleanup scheduler ships. Operators may run maintenance manually:

```sql
-- Expired delivery tokens, after a grace period.
DELETE FROM delivery_tokens
 WHERE expires_at < now() - interval '7 days';

-- Expired sessions, after a grace period.
DELETE FROM auth_sessions
 WHERE expires_at < now() - interval '7 days';
```

Orphaned file review is a manual heuristic:

```sql
SELECT file_id, storage_path
  FROM file_attachments
 WHERE last_downloaded_at IS NULL
   AND created_at < now() - interval '14 days';
```

Review before deleting blobs: a valid file whose message has not been opened yet
matches this query.
