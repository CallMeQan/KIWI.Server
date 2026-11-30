# Feature Catalog

Every feature of the server, where to find it, and where it is explained.

## HTTP API

| Feature | Entry point | Read |
|---|---|---|
| Liveness check | `GET /api/health` | [Health](../api/health.md) |
| Register with two public keys | `POST /api/auth/register` | [Auth](../api/auth.md) |
| Log in (ends the older session) | `POST /api/auth/login` | [Auth](../api/auth.md) |
| Log out | `POST /api/auth/logout` | [Auth](../api/auth.md) |
| Read my account | `GET /api/auth/me` | [Auth](../api/auth.md) |
| Find a user by exact username | `GET /api/users/search` | [Users](../api/users.md) |
| Replace my key bundle | `PUT /api/keys/bundle` | [Keys](../api/keys.md) |
| Read a user's key bundle | `GET /api/keys/bundle/{userId}` | [Keys](../api/keys.md) |
| Open a direct conversation | `POST /api/conversations/direct` | [Conversations](../api/conversations.md) |
| Create a group | `POST /api/conversations/group` | [Conversations](../api/conversations.md) |
| List my conversations | `GET /api/conversations` | [Conversations](../api/conversations.md) |
| Read one conversation | `GET /api/conversations/{id}` | [Conversations](../api/conversations.md) |
| Change group info | `PUT /api/conversations/{id}/meta` | [Conversations](../api/conversations.md) |
| Add a member | `POST /api/conversations/{id}/members` | [Conversations](../api/conversations.md) |
| Kick a member | `DELETE /api/conversations/{id}/members/{userId}` | [Conversations](../api/conversations.md) |
| Make an invite code | `POST /api/conversations/{id}/invites` | [Conversations](../api/conversations.md) |
| Revoke the invite code | `DELETE /api/conversations/{id}/invites` | [Conversations](../api/conversations.md) |
| Join with an invite code | `POST /api/conversations/join` | [Conversations](../api/conversations.md) |
| Leave a group | `POST /api/conversations/{id}/leave` | [Conversations](../api/conversations.md) |
| Delete a group | `DELETE /api/conversations/{id}` | [Conversations](../api/conversations.md) |
| Send a message | `POST /api/messages` | [Messages](../api/messages.md) |
| Read conversation history | `GET /api/messages/{conversationId}` | [Messages](../api/messages.md) |
| Sync all conversations | `GET /api/sync` | [Sync](../api/sync.md) |
| Get an upload token | `POST /api/files/token` | [Files](../api/files.md) |
| Upload an encrypted file | `POST /api/files` | [Files](../api/files.md) |
| Download an encrypted file | `GET /api/files/{fileId}` | [Files](../api/files.md) |

## WebSocket

| Feature | Entry point | Read |
|---|---|---|
| Connect with a login token | `/ws?token=<jwt>` | [WebSocket](../websocket.md) |
| Keep-alive | `PING` and `PONG` | [WebSocket](../websocket.md) |
| Send a message | `MESSAGE` envelope, answered by `ACK` or `ERROR` | [WebSocket](../websocket.md) |
| Receive messages | `MESSAGE` push | [WebSocket](../websocket.md) |
| Conversation events | `CONVERSATION_CHANGED`, `CONVERSATION_REMOVED`, `CONVERSATION_DELETED` | [WebSocket](../websocket.md) |
| Close on logout, new login, or token expiry | close code 1008 | [WebSocket](../websocket.md) |

## Behavior of the server

| Feature | What happens | Read |
|---|---|---|
| Blind relay | Ciphertext, IVs, group info, keys, and files are stored as they are and never read | [Security](../security.md) |
| Bearer authentication | Signature, issuer, expiry, and the database session are checked on each request | [Security](../security.md) |
| One active session per user | A new login revokes the old session and closes its sockets | [Auth](../api/auth.md) |
| Sender from the login | The sender id is never taken from the request | [Messages](../api/messages.md) |
| Safe repeat of a send | Same `clientMsgId` returns the first message with `duplicate: true` | [Messages](../api/messages.md) |
| Group epoch | Goes up when members join, leave, are added, or are kicked. Messages from a future epoch get `409`. | [Groups](groups.md) |
| History floor | A member cannot read messages from before they joined | [Groups](groups.md) |
| Targeted sender keys | A `SENDER_KEY` is visible only to its recipient (in history, sync, and push) | [Messaging and sync](messaging.md) |
| Owner-only group actions | Info change, add, kick, invites, delete | [Groups](groups.md) |
| Invite codes | One active hashed code per group, many uses, expires (default 24 hours) | [Groups](groups.md) |
| Group deleted when the last owner leaves | The group and its messages are removed | [Groups](groups.md) |
| One direct chat per pair | Race-safe. Opening it again returns the same one. | [Conversations](../api/conversations.md) |
| Client-owned sync cursor | The server never stores your position | [Sync](../api/sync.md) |
| Paging | Default 100, max 1000 | [API conventions](../api/README.md) |
| File storage | Bytes on disk, metadata in PostgreSQL, up to 25 MiB | [Files](../api/files.md) |
| Single-use upload tokens | 10 minutes, hashed at rest | [Files](../api/files.md) |
| Save first, push second | Events are sent only after the database commit | [Architecture](../architecture.md) |
| Standard JSON errors | `{"success": false, "message": ..., "data": null}` for every error | [API conventions](../api/README.md) |
| Schema initializer | Applies `schema.sql` safely many times (`gradlew migrate`, Docker entrypoint) | [Database](../database.md) |
| Docker image and Compose | Server and PostgreSQL, non-root user, health check | [Setup](../setup.md) |
| CI | GitHub Actions builds and tests with a real PostgreSQL | [Setup](../setup.md) |

## Stored but not available through the API yet

These exist in the database or in the responses, but nothing sets them yet.

| Item | State |
|---|---|
| `displayName` in `GET /api/auth/me` | Always `null`. There is no API to set it. |
| `profiles.avatar_blob_id` | Not used |
| `conversation_members.last_read_at` | Not used |
| `users.deleted_at` (soft delete) | Respected by login, search, and key lookup, but no API deletes an account |
| Deleting expired sessions and upload tokens | Code exists, but nothing calls it |

## Out of scope

The server has no content encryption or decryption, key verification, delivery
or read receipts, online status, typing signals, push notifications,
multi-device support, rate limiting, CORS, HTTPS, or automatic clean-up. See
[Security](../security.md).
