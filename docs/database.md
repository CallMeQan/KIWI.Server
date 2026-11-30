# Database

KIWI uses PostgreSQL. The schema is one file:
[`src/main/resources/schema.sql`](../src/main/resources/schema.sql).

- Every statement uses `IF NOT EXISTS`, so you can run it again and again.
- It runs inside one transaction. Either everything is applied or nothing is.
- It only **creates** missing objects. It does not change a column that already
  exists with a different type. There are no numbered migrations.
- Apply it with `.\gradlew.bat migrate`, or let the Docker entrypoint do it.
  The server does not apply it by itself.

All times are `TIMESTAMPTZ` (UTC in the API). All ids are `BIGINT` created by
`GENERATED ALWAYS AS IDENTITY`, except `auth_sessions.session_id` (a UUID).

## Tables at a glance

```text
users ─┬─ profiles               (1:1)
       ├─ auth_sessions          (login sessions)
       ├─ key_bundles            (1:1, two public keys)
       └─ conversation_members ─── conversations ─┬─ messages
                                                  └─ group_invite_codes

delivery_tokens      (upload tokens, no link to users)
file_attachments     (file blobs, no link to users or messages)
```

## `users`

| Column | Type | Notes |
|---|---|---|
| `id` | bigint, primary key | |
| `username` | varchar(100) | Unique. 3 to 100 characters. Case-sensitive. |
| `password_hash` | varchar(256) | BCrypt hash. Never sent in any response. |
| `created_at` | timestamptz | |
| `deleted_at` | timestamptz, null | Soft delete. Deleted users cannot log in or be found. No API sets it yet. |

## `profiles`

One row per user, created empty at registration.

| Column | Type | Notes |
|---|---|---|
| `user_id` | bigint, primary key | Foreign key to `users`, cascade delete. |
| `display_name` | varchar(100), null | Returned by `GET /api/auth/me`. No API sets it yet, so it is `null`. |
| `avatar_blob_id` | bigint, null | Reserved. Not used yet. |
| `updated_at` | timestamptz | |

## `auth_sessions`

One row per login. The JWT holds the `session_id` (claim `sid`).

| Column | Type | Notes |
|---|---|---|
| `session_id` | uuid, primary key | |
| `user_id` | bigint | Foreign key to `users`, cascade delete. |
| `created_at` | timestamptz | |
| `expires_at` | timestamptz | Must be after `created_at`. |
| `revoked_at` | timestamptz, null | Set by logout or by a newer login. |

Indexes: a **unique partial index** allows only one row per user where
`revoked_at IS NULL` (one active session per user). Another partial index on
`expires_at` helps clean-up.

A session is active when `revoked_at IS NULL` and `expires_at > now()`.

## `key_bundles`

| Column | Type | Notes |
|---|---|---|
| `user_id` | bigint, primary key | Foreign key to `users`, cascade delete. |
| `encryption_public_key` | text | Stored as sent. |
| `identity_signing_public_key` | text | Stored as sent. |
| `updated_at` | timestamptz | |

## `conversations`

| Column | Type | Notes |
|---|---|---|
| `conversation_id` | bigint, primary key | |
| `type` | varchar(10) | `DIRECT` or `GROUP`. |
| `encrypted_meta` | text, null | Encrypted group info. `null` for direct chats. |
| `direct_user_low` | bigint, null | Smaller user id of a direct chat. |
| `direct_user_high` | bigint, null | Larger user id of a direct chat. |
| `last_msg_id` | bigint, default 0 | Id of the newest message. Used for ordering and for the history floor. |
| `epoch` | bigint, default 0 | Group member-list version. Never below 0. |
| `created_at` | timestamptz | |

Checks and indexes:

- A `DIRECT` row must have both user ids and `low < high`. A `GROUP` row must
  have neither.
- A unique partial index on `(direct_user_low, direct_user_high)` for `DIRECT`
  rows gives exactly one direct conversation per pair of users.

## `conversation_members`

Primary key: `(conversation_id, user_id)`. Both are foreign keys with cascade
delete. Index `idx_cm_user` on `(user_id, conversation_id)` finds a user's
conversations.

| Column | Type | Notes |
|---|---|---|
| `role` | varchar(10) | `OWNER` or `MEMBER`. Direct chats have only `MEMBER`. |
| `joined_at` | timestamptz | |
| `history_floor_msg_id` | bigint, default 0 | The member can only see messages with an id above this value. Set to `last_msg_id` when a member joins a group. |
| `last_read_at` | timestamptz, null | Reserved. Not used yet. |

When a member leaves or is kicked, the row is deleted.

## `messages`

| Column | Type | Notes |
|---|---|---|
| `message_id` | bigint, primary key | Also the "sequence" and the sync cursor. |
| `conversation_id` | bigint | Foreign key, cascade delete. |
| `sender_id` | bigint | Foreign key to `users`. Set by the server from the login. |
| `recipient_id` | bigint, null | Only for `SENDER_KEY`. |
| `epoch` | bigint, null | Group messages only. |
| `ciphertext` | text | Stored as sent. |
| `iv` | varchar(64) | Stored as sent. |
| `msg_type` | varchar(20) | `TEXT`, `FILE_KEY`, or `SENDER_KEY`. |
| `client_msg_id` | varchar(64) | Chosen by the client, 1 to 64 characters. |
| `created_at` | timestamptz | |

Checks and indexes:

- `recipient_id` must be set for `SENDER_KEY` and must be `NULL` for other types.
- `idx_messages_conv_id` on `(conversation_id, message_id)` serves history.
- `idx_messages_sync` on `(message_id)` for rows with no recipient serves sync.
- `ux_messages_dedup` is unique on
  `(conversation_id, sender_id, COALESCE(recipient_id, 0), client_msg_id)`.
  A repeated send hits this index and returns the first message instead.

## `group_invite_codes`

| Column | Type | Notes |
|---|---|---|
| `invite_id` | bigint, primary key | |
| `conversation_id` | bigint | Foreign key, cascade delete. |
| `code_hash` | text | SHA-256 of the code, as 64 lowercase hex characters. The raw code is never stored. Unique. |
| `created_by` | bigint | The owner who made it. |
| `created_at`, `expires_at` | timestamptz | `expires_at` is after `created_at`. |
| `revoked_at` | timestamptz, null | Set when replaced, revoked, or when a member is kicked. |

A unique partial index allows only one row per conversation where
`revoked_at IS NULL` (one active code per group).

## `delivery_tokens`

Single-use upload tokens. They are not linked to any user.

| Column | Type | Notes |
|---|---|---|
| `token_hash` | text, primary key | SHA-256 of the token, 64 lowercase hex characters. |
| `issued_at`, `expires_at` | timestamptz | Life is 10 minutes. |
| `used_at` | timestamptz, null | Set when the token is used. |

## `file_attachments`

| Column | Type | Notes |
|---|---|---|
| `file_id` | bigint, primary key | |
| `storage_path` | varchar(512) | Path relative to the upload folder, like `files/<uuid>.bin`. |
| `ciphertext_size` | bigint | Above 0 and at most 26,214,400. |
| `created_at` | timestamptz | |
| `last_downloaded_at` | timestamptz, null | Set on the first download. |

No user and no message is stored with a file. The partial index
`idx_files_orphan_candidate` lists files that were never downloaded, to help
find unused files.

## Deleting data

| Event | What is removed |
|---|---|
| Group deleted (or last owner leaves) | The conversation. Its members, messages, and invite codes go with it (cascade). Files on disk stay. |
| Member leaves or is kicked | Only their `conversation_members` row. Messages stay. |
| User row deleted (not done by any API) | Sessions, profile, key bundle, memberships, and their messages (cascade). |

## Clean-up that is not automatic

The code has methods to delete expired sessions and expired upload tokens
(`deleteExpired`), but nothing calls them. Old rows in `auth_sessions` and
`delivery_tokens`, and unused files in the upload folder, stay until you remove
them. Run your own scheduled job if the tables grow.
