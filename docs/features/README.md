# Feature Catalog

Every server feature, its entry point, and the document that covers it.

## HTTP API

| Feature | Entry point | Document |
|---|---|---|
| Liveness check | `GET /api/health` | [Health](../api/health.md) |
| Register account with keys and JWT | `POST /api/auth/register` | [Auth](../api/auth.md) |
| Log in, revoke older session | `POST /api/auth/login` | [Auth](../api/auth.md) |
| Log out current session | `POST /api/auth/logout` | [Auth](../api/auth.md) |
| Read current account | `GET /api/auth/me` | [Auth](../api/auth.md) |
| Search user by exact username | `GET /api/users/search` | [Users](../api/users.md) |
| Upload or rotate key bundle | `PUT /api/keys/bundle` | [Keys](../api/keys.md) |
| Fetch key bundle | `GET /api/keys/bundle/{userId}` | [Keys](../api/keys.md) |
| Fetch key bundle alias | `GET /api/keys/{userId}` | [Keys](../api/keys.md) |
| Create or reopen direct conversation | `POST /api/conversations/direct` | [Conversations](../api/conversations.md) |
| Create group | `POST /api/conversations/group` | [Conversations](../api/conversations.md) |
| List conversations | `GET /api/conversations` | [Conversations](../api/conversations.md) |
| Read one conversation | `GET /api/conversations/{id}` | [Conversations](../api/conversations.md) |
| Replace group metadata | `PUT /api/conversations/{id}/meta` | [Conversations](../api/conversations.md) |
| Add group member | `POST /api/conversations/{id}/members` | [Conversations](../api/conversations.md) |
| Mint group invite | `POST /api/conversations/{id}/invites` | [Conversations](../api/conversations.md) |
| Revoke group invite | `DELETE /api/conversations/{id}/invites` | [Conversations](../api/conversations.md) |
| Join group by invite | `POST /api/conversations/join` | [Conversations](../api/conversations.md) |
| Leave group | `POST /api/conversations/{id}/leave` | [Conversations](../api/conversations.md) |
| Kick member | `DELETE /api/conversations/{id}/members/{userId}` | [Conversations](../api/conversations.md) |
| Delete group | `DELETE /api/conversations/{id}` | [Conversations](../api/conversations.md) |
| Send message | `POST /api/messages` | [Messages](../api/messages.md) |
| Read conversation history | `GET /api/messages/{conversationId}` | [Messages](../api/messages.md) |
| Global sync stream | `GET /api/sync` | [Sync](../api/sync.md) |
| Mint upload token | `POST /api/files/token` | [Files](../api/files.md) |
| Upload encrypted blob | `POST /api/files` | [Files](../api/files.md) |
| Download encrypted blob | `GET /api/files/{fileId}` | [Files](../api/files.md) |

## Server behavior

| Feature | Behavior | Document |
|---|---|---|
| Bearer authentication | JWT signature, issuer, expiry, and server session checked on every protected request | [Security](../security.md) |
| Public route allowlist | Health, register, login, and exact file-upload route | [Security](../security.md) |
| Single active session | Login revokes older sessions and closes old sockets | [Auth](../api/auth.md) |
| Exact user search | Authenticated, case-sensitive username lookup; returns only `userId` and `username` | [Users](../api/users.md) |
| Sender attribution | Sender always comes from the authenticated session | [Messages](../api/messages.md) |
| Message types | `TEXT`, `FILE_KEY`, `SENDER_KEY` only | [Messages](../api/messages.md) |
| Group epoch rule | Required for group sends; accept `epoch <= current`; reject future with `409` | [Messages](../api/messages.md) |
| Sender-key routing | `SENDER_KEY` requires a member recipient, never the sender, group only | [Messages](../api/messages.md) |
| Targeted push and sync | `SENDER_KEY` visible only to its recipient | [WebSocket](../websocket.md), [Sync](../api/sync.md) |
| Idempotent send | Composite `clientMsgId` dedup returns original, no repush | [Messages](../api/messages.md) |
| History floor | New group members cannot read pre-join messages | [Conversations](../api/conversations.md) |
| Invite membership | One active owner-issued hash code per group, unlimited-use while active, join bumps the epoch; kick revokes | [Conversations](../api/conversations.md) |
| Owner-only group operations | Add, invite mint/revoke, kick, metadata, delete, non-final leave gate | [Conversations](../api/conversations.md) |
| Final owner leave deletes group | Hard delete with cascade and `CONVERSATION_DELETED` | [Conversations](../api/conversations.md) |
| Direct conversation idempotency | Race-safe unique pair; reopening returns the same conversation | [Conversations](../api/conversations.md) |
| Client-owned sync cursor | Server never advances `since` | [Sync](../api/sync.md) |
| Pagination | Default 100, maximum 1000, `nextCursor` and `hasMore` | [API conventions](../api/README.md) |
| Opaque file storage | Blob on disk, metadata in PostgreSQL, no uploader attribution | [Files](../api/files.md) |
| Single-use upload tokens | 32 random bytes, SHA-256 hash stored, 10-minute TTL | [Files](../api/files.md) |
| WebSocket authentication | `?token=<jwt>` at upgrade, rechecked per message | [WebSocket](../websocket.md) |
| WebSocket events | `MESSAGE`, `ACK`, `ERROR`, `CONVERSATION_CHANGED` (`MEMBER_JOINED` included), `CONVERSATION_REMOVED`, `CONVERSATION_DELETED` | [WebSocket](../websocket.md) |
| Migration runner | Versioned, checksummed, forward-only SQL | [Database](../database.md) |
| Docker startup | Wait for DB, migrate, then exec server | [Deployment](../deployment.md) |
| Healthcheck | Container probes `/api/health` | [Deployment](../deployment.md) |
| Security invariant test | Scans packages for content cryptography | [Testing](../testing.md) |

## Out of scope

The server intentionally has no content encryption/decryption, key
verification, delivery or read receipts, presence, typing, push notifications,
multi-device support, rate limiting, CORS, automatic orphan cleanup, or CI
pipeline. See [Architecture](../architecture.md) and [Security](../security.md).
