# MVP.md — KIWI Server

**Status:** implemented against `expected_flow.md`.
**Authority:** `expected_flow.md` > this document.

KIWI is the server half of a university E2EE messaging project ("OOP with
Java"). It relays and stores encrypted data without accessing plaintext or
private keys. It is a learning project, not a production service.

## 1. Scope

Implemented:

- Register with username, password, encryption public key, identity signing
  public key; one transaction; returns 201 with an access JWT.
- Login, logout, current account; one active session per user; logout closes
  the WebSocket.
- Two-key public bundles: `encryptionPublicKey`, `identitySigningPublicKey`.
- Direct conversations: idempotent, race-safe for the same pair.
- Groups: owner-only add, kick, metadata update, delete; member leave.
- Group `epoch`: initialized to 0; bumped in the same transaction as member
  add, kick, or leave.
- Messages: `TEXT`, `FILE_KEY`, `SENDER_KEY`; server-derived `sender_id`.
- `SENDER_KEY`: requires `recipientId`; stored and delivered only to that
  member; never fanned out to the group.
- Group message epoch rule: `0 <= epoch <= conversations.epoch`; future epoch
  returns 409.
- Client-message dedup per `(conversation, sender, recipient, clientMsgId)`.
- Global sync stream `GET /api/sync` over all memberships, ordered by global
  message id; sender-key packages filtered to the caller; history floor
  respected; client-managed cursor; max 1000.
- Conversation history read `GET /api/messages/{id}`; no cursor writes.
- WebSocket push/ACK with sender, recipient, epoch, sequence.
- Encrypted file blobs with single-use delivery tokens.
- Uniform JSON envelope and central error mapping.
- Versioned migrations `V1`–`V3`, JUnit 5 suite.

Out of scope:

- Client crypto (X3DH, Sender Keys, key verification).
- Server-side key parsing/signature verification.
- Delivery receipts, presence, typing, read receipts.
- Multi-device sessions.
- Rate limiting, CORS, cleanup scheduler, CI.

## 2. Stack

| Layer | Choice |
|---|---|
| Language | Java 25 |
| Build | Gradle, Groovy DSL |
| HTTP | Jetty 12 ee10, Jakarta Servlet 6 |
| WebSocket | Jetty 12 native |
| JSON | Gson |
| Database | PostgreSQL 16+ |
| DB access | Hand-written DAOs, `PreparedStatement`, no ORM |
| Passwords | BCrypt |
| Tokens | JWT HS256 + server-side session row |

## 3. Architecture

| Layer | Packages |
|---|---|
| Model | `model`, `dao`, `service` |
| View | `dto`, `view` |
| Controller | `http`, `ws` |

Every DAO and domain service is an interface plus `…Impl`. `Main` is the only
composition root. Controllers never serialize entities directly.

`Conversation` is abstract with `DirectConversation` and `GroupConversation`
subclasses; `ConversationDao.findById` returns the correct subclass.

## 4. Domain and schema

Key tables:

- `users`, `profiles`, `auth_sessions` — identity and sessions.
- `key_bundles` — `encryption_public_key`, `identity_signing_public_key`.
- `conversations` — `type`, `encrypted_meta`, `last_msg_id`, `epoch`.
- `conversation_members` — role, history floor; no server cursor.
- `group_invite_codes` — SHA-256 code hash, owner, expiry, revocation.
- `messages` — `message_id`, conversation, server-derived sender,
  optional recipient, optional epoch, ciphertext, iv, type, client msg id.
- `file_attachments`, `delivery_tokens`.

Schema history:

- `V1__initial_schema.sql` — baseline.
- `V2__expected_flow.sql` — destructive dev reset; brings the schema to this
  document (attributed messages, epoch, two-key bundles, recipient routing).
- `V3__remove_group_invites.sql` — drops the old invite-code membership.
- `V4__restore_group_invites.sql` — restores owner-issued invite codes.

`V2` intentionally clears user-owned data. Users register again.

## 5. HTTP API

All routes are under `/api`; responses use
`{"success": bool, "message": string|null, "data": object|null}`.

| Method | Path |
|---|---|
| GET | `/api/health` |
| POST | `/api/auth/register` |
| POST | `/api/auth/login` |
| POST | `/api/auth/logout` |
| GET | `/api/auth/me` |
| GET | `/api/users/search?username=` |
| PUT | `/api/keys/bundle` |
| GET | `/api/keys/bundle/{userId}` |
| GET | `/api/keys/{userId}` (alias) |
| POST | `/api/conversations/direct` |
| POST | `/api/conversations/group` |
| GET | `/api/conversations` |
| GET | `/api/conversations/{id}` |
| PUT | `/api/conversations/{id}/meta` |
| POST | `/api/conversations/{id}/members` |
| POST | `/api/conversations/{id}/invites` |
| DELETE | `/api/conversations/{id}/invites` |
| POST | `/api/conversations/join` |
| POST | `/api/conversations/{id}/leave` |
| DELETE | `/api/conversations/{id}/members/{userId}` |
| DELETE | `/api/conversations/{id}` |
| POST | `/api/messages` |
| GET | `/api/messages/{conversationId}?since=&limit=` |
| GET | `/api/sync?since=&limit=` |
| POST | `/api/files/token` |
| POST | `/api/files` |
| GET | `/api/files/{fileId}` |

Message rules:

1. Sender id always comes from the authenticated session.
2. Group messages require `epoch` in `[0, conversations.epoch]`, else 409.
3. Direct messages store `epoch = NULL`.
4. `SENDER_KEY` requires a member `recipientId`, not the sender, and a group
   conversation; otherwise 400/403.
5. `TEXT`/`FILE_KEY` carrying `recipientId` is rejected with 400.
6. Dedup is `(conversation, sender, recipient, clientMessageId)`; a retry
   returns the original message id/sequence with `duplicate: true` and no
   re-push.
7. History and sync never move a server cursor.

Page size defaults to 100, maximum 1000.

Status codes: `400`, `401`, `403`, `404`, `405`, `409`, `413`, `500`. Every
`401` carries `WWW-Authenticate: Bearer`.

## 6. WebSocket

`ws://<host>:<port>/ws?token=<jwt>`; plain HTTP returns `426`.

Client → server: `PING`, `MESSAGE`.
Server → client: `PONG`, `MESSAGE`, `ACK`, `ERROR`,
`CONVERSATION_CHANGED`, `CONVERSATION_REMOVED`, `CONVERSATION_DELETED`.

- Upgrade verifies JWT and session row; failure closes with `1008`.
- Persist before push; push is best-effort.
- Push excludes the submitting socket for WS sends.
- `SENDER_KEY` push goes only to `recipientId`.
- `MESSAGE`/`ACK` carry `senderId`, `recipientId`, `epoch`, `sequence`.
- Conversation events carry `epoch`; member events carry `affectedUserId`.
- No replay after reconnect: HTTP history/sync is the recovery path.

## 7. Security invariants

1. No content cryptography on the server.
2. `ciphertext`, `iv`, `encryptedMeta` stored and returned verbatim.
3. Sender attribution is server-derived; content stays sealed.
4. Every send, fetch, sync, and socket message checks membership.
5. `SENDER_KEY` is routed only to its recipient.
6. Owner-only group operations are enforced server-side.
7. Logs never contain passwords, JWTs, ciphertext, IVs, keys, or raw invite
   codes.
8. Invite codes are stored only as SHA-256 hashes.
9. `SecurityInvariantTest` scans the source for forbidden crypto imports.

## 8. Operations

- Uploads live under `KIWI_UPLOAD_DIR/files/<uuid>.bin`.
- `/api/health` does not require the database.
- Cleanup is manual; there is no scheduler.
- `.\gradlew.bat migrate` applies pending migrations and refuses checksum
  drift.

## 9. Build and test

```powershell
.\gradlew.bat migrate
.\gradlew.bat clean test
```

With `KIWI_TEST_DB_URL`, `KIWI_TEST_DB_USER`, `KIWI_TEST_DB_PASSWORD` set, the
database-backed suite runs for real; without them, those tests skip.

## 10. Acceptance shape

The suite proves: register→JWT with stored keys; bundle round-trip; direct
idempotency/concurrency; add-member owner check + epoch bump + notification;
concurrent add bumps once; owner-only invite mint/revoke with one active code;
invite join sets the floor and bumps the epoch once; expired/revoked codes
reject non-members; kick revokes the active code; epoch ≤ accepted / > rejected;
sender-key routed only to its recipient over WS and sync; sync stream/history
floor/cursor/limit 1000; history reads never move a cursor; owner leave gate and
final-leave deletion; ciphertext verbatim; no content-crypto imports.
