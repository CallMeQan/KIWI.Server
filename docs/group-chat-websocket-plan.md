# KIWI Server — Group Chat, Group Management, and WebSocket Plan

**Date:** 2026-10-28  
**Status:** Implemented. Stages 0–5 complete.

**Base contract:** `src/main/resources/schema.sql` is the source of truth.  
**Feature README:** `docs/group-chat-websocket.md`.

**Scope:** Server-side only. 1:1 chat, group chat, group lifecycle, invite links, message relay, WebSocket push, offline catch-up.  
**Core invariant:** the server remains a blind relay. It never reads message plaintext, group metadata plaintext, or group key material.

---

## 1. Intent

The server already has accounts, JWT sessions, public key bundles, and encrypted file storage. It has no conversation, message, or WebSocket implementation. `Main.java` contains TODO comments for both features; `http/WebSocketServlet.java` is an empty stub.

This plan adds:

1. 1:1 conversation creation.
2. Group creation and owner-controlled management.
3. Short-code invite links.
4. Encrypted message send and fetch over HTTP.
5. Realtime message push over WebSocket.
6. Owner kick, member leave, and owner hard delete.
7. An encrypted group-removal event and a client-side group-key rotation contract, with server-side membership checks as the authoritative access control.

The product flow is the one agreed in the design conversation:

- Alice creates a group and becomes `OWNER`.
- Alice mints a short invite code. Bob and Charlie redeem it while authenticated and join as `MEMBER`.
- Bob and Charlie can chat and leave. They cannot invite, kick, change group metadata, or delete the group.
- Alice can kick Bob. Alice can delete the group. Deletion hard-deletes the conversation, memberships, messages, and invite rows.
- Messages are kept permanently while the group exists. A new member starts at the join point and cannot decrypt older messages.
- Removal combines three layers: server-side membership revocation, an encrypted removal event, and client-side group-key rotation.

---

## 2. Goals, Non-Goals, Anti-Goals

### 2.1 Goals

- Direct conversation creation is idempotent per user pair.
- Group creation makes the creator `OWNER` in the same transaction.
- Owner-only operations are enforced by the server for this feature: mint/revoke invites, kick, update encrypted metadata, delete group.
- Every member can list, read, send, fetch history, and leave.
- Invite codes are short, unguessable, multi-use, expiring, and revocable.
- Invite codes are stored only as hashes. The raw code is returned once.
- New members get a delivery cursor and a history floor initialized to the conversation's current `last_msg_id`. They cannot fetch pre-join history, even with `?since=0`.
- Every message is persisted before it is pushed.
- WebSocket delivery is best-effort realtime. HTTP fetch is the durable sync path.
- HTTP fetch advances the cursor only after the response is written. A dropped response does not skip messages.
- Per-member delivery cursors work for groups. One member fetching does not consume messages for another.
- Removed members are rejected by the server for send, fetch, and history on the next request.
- Owner delete removes all related rows through `ON DELETE CASCADE`.
- The server never parses `ciphertext`, `iv`, `encrypted_meta`, or group key payloads.

### 2.2 Non-Goals

- Multi-device support. The auth model allows one active session per user.
- Server-side group admin checks beyond the explicit owner rules in this plan.
- Server-generated plaintext system messages.
- Server-side group key generation, wrapping, distribution, or verification.
- Message editing, deletion, reactions, read receipts, typing indicators, presence, or calls.
- Push notifications to mobile devices.
- Direct-conversation deletion or leaving.
- Ownership transfer.
- Rate limiting. It is documented as a production blocker.
- Automatic cleanup of expired invite rows. A manual SQL statement is provided.
- Recovering old messages for a new member.
- Hiding membership lists from current members. The server returns `memberIds`; the client already needs them for key distribution.

### 2.3 Anti-Goals

- A group key stored in plaintext on the server.
- A server-generated `SYSTEM` message that leaks "Alice removed Bob" to the relay.
- Delivering a removed member the new group key.
- Treating a WebSocket push as proof of durable delivery.
- Returning old ciphertext to a new member who cannot decrypt it.
- Letting a member use the invite endpoint, the kick endpoint, the metadata endpoint, or the delete endpoint.
- Hard-deleting a group without deleting its messages and invites.
- Logging JWTs, invite codes, ciphertext, IVs, or group key material.

---

## 3. Current State

Verified on 2026-10-28:

- Build: Java 21, Gradle, Jetty 12 `ee10`, Gson, PostgreSQL JDBC, SLF4J/Logback.
- `build.gradle` already includes `jetty-ee10-websocket-jetty-server:12.0.40`.
- Auth is implemented: register, login, logout, `GET /api/auth/me`, JWT plus `auth_sessions` revocation, one active session per user.
- Key bundles and file attachments are implemented.
- `AuthFilter` protects every `/api/*` route except `OPTIONS`, `/api/health`, `/api/auth/register`, `/api/auth/login`, and exactly `POST /api/files`.
- `Database` supports `withConnection` and `inTransaction` with a thread-local transaction connection. No ORM.
- `BaseServlet` provides the uniform envelope, JSON body limit, method checks, and authenticated user ID.
- There is no `Conversation`, `Message`, `ConversationDao`, `MessageDao`, `ConversationService`, `MessageService`, or WebSocket implementation.
- `schema.sql` already has `conversations`, `conversation_members`, and `messages`. It has no invite table.

---

## 4. Binding Decisions

These decisions resolve gaps in the older documents and in the schema comments.

1. **Unified conversation routes.** Use `/api/conversations` for both `DIRECT` and `GROUP`. Do not add a separate `/api/group` tree.
2. **HTTP for state changes.** Create, join, leave, kick, delete, metadata, invites, and history are HTTP endpoints. WebSocket carries only realtime push and message submission.
3. **Owner rules are server-enforced in this feature.** The old MVP said clients enforce owner-only operations. This feature requires server enforcement: only `OWNER` can mint/revoke invites, kick, update group metadata, or delete the group.
4. **Owner cannot leave.** The owner must delete the group or keep it. Ownership transfer is out of scope. A member-only `leave` endpoint rejects the owner with `403`.
5. **One active invite per group.** Minting a new code revokes the previous active code in the same transaction. There is one short code at a time. The endpoint returns the raw code once.
6. **Invite code is a bearer secret.** It is 12 Crockford Base32 characters (60 bits), displayed with optional hyphens. The server normalizes by uppercasing and removing hyphens/spaces before hashing. Only the lowercase SHA-256 hex digest is stored.
7. **Invite code is sent in a JSON body, not a URL path or query.** This keeps it out of access logs and browser history.
8. **New members start at join point.** Membership insert initializes both `last_delivered_msg_id` and `history_floor_msg_id` to `conversations.last_msg_id` in the same transaction. Fetch clamps `since` to the floor, so `?since=0` cannot retrieve pre-join ciphertext. The client shows "messages before you joined are unavailable".
9. **Group deletion is hard deletion.** `DELETE /api/conversations/{id}` removes the conversation row. The existing foreign keys cascade to `conversation_members`, `messages`, and the new invite table. No tombstone remains.
10. **One shared group key per epoch, owned by the client.** The server never sees it. The owner generates/rotates it and wraps it per member. `SENDER_KEY_DIST` messages carry the wrapped keys. The server relays them as opaque ciphertext.
11. **Owner is the rotator.** On kick, the owner rotates immediately after the server removes the member. On leave, rotation happens when the owner next observes the roster change. Until then, remaining members may still use the old epoch; the removed member already knows that old key. This window is documented as an MVP limitation.
12. **Removal event is encrypted and best-effort.** It is a normal `TEXT` message whose decrypted payload contains a client-defined `GROUP_EVENT`. The server cannot distinguish it from a chat message. Membership rows and server checks are authoritative; the event is UX and rotation triggering.
13. **WebSocket push does not advance the delivery cursor.** Only HTTP `GET /api/messages/{conversationId}` advances `last_delivered_msg_id`, and only after the response is written. Pushes are at-least-once; clients deduplicate by `messageId`.
14. **No stored sender attribution.** `messages` has no `sender_id`. Message submission is authenticated, so the server transiently knows the submitting account for membership and push; it never stores or returns that link. Sealed sender is out of scope. Clients deduplicate their own messages by `clientMsgId`.
15. **Message types stay unchanged.** Use `TEXT`, `FILE_KEY`, and `SENDER_KEY_DIST` from the existing check constraint. Group events, welcome payloads, and key wrappers are inside the client-encrypted payload. No `SYSTEM` type and no schema change to `messages`.
16. **Deleted message rows are gone.** No per-message delete endpoint. Only group deletion removes messages.
17. **WebSocket auth uses `?token=<jwt>`.** This is required for browser clients that cannot set headers during the upgrade. The token is never logged and the query string is not logged.
18. **Session revocation and expiry close WebSocket sessions.** Login and logout revoke old sessions. The WebSocket registry is notified and closes matching sockets with `1008`. Each socket is also scheduled to close at the JWT/session expiry.
19. **No server-side rate limiting for invite redemption.** The code has 60 bits of entropy, which makes online brute force impractical, but a production deployment still needs per-IP throttling.
20. **Schema changes are limited to two things.** Add the `group_invite_codes` table and add `conversation_members.history_floor_msg_id`. Do not otherwise change `conversations`, `conversation_members`, or `messages`.
21. **Kick revokes the active invite.** The kicked member knows the current code; without revocation they could rejoin immediately. The kick transaction revokes the group's active invite. Leave does not revoke the code.
22. **Already-member join is idempotent after expiry.** Join resolves the code row even when it is expired or revoked, checks membership first, and returns the existing conversation. Active-code checks apply only to non-members.
23. **The server cursor is per user, not per tab.** Multi-tab clients should send their own local `since` for catch-up. HTTP fetch remains correct but may return duplicates across tabs; clients deduplicate by `messageId`.

---

## 5. Schema Change

Two schema changes are required. Also update the `messages` table comment: message submission is authenticated, the server transiently knows the submitter for membership and push, and no sender attribution is stored. The old "See delivery_tokens for the submission path" text is stale; sealed sender remains out of scope.

### 5.1 Add a join-history floor

Add this column to `conversation_members` in `schema.sql`:

```sql
history_floor_msg_id BIGINT NOT NULL DEFAULT 0,
CONSTRAINT ck_cm_history_floor_nonneg CHECK (history_floor_msg_id >= 0)
```

Comment:

```sql
COMMENT
ON COLUMN conversation_members.history_floor_msg_id IS 'Lowest message_id this member may fetch. Set to conversations.last_msg_id when a member joins a GROUP, so pre-join ciphertext cannot be retrieved even with ?since=0. 0 for direct conversations and for the owner at group creation.';
```

Rules:

- Direct members: `0`.
- Group owner at creation: `0`.
- Group member at join: `conversations.last_msg_id` at the moment of join, read under the conversation row lock.
- Fetch uses `effectiveCursor = GREATEST(requestedSinceOrCursor, history_floor_msg_id)`.
- Existing rows migrate with `0`, so current members keep full history.

Migration:

```sql
ALTER TABLE conversation_members
    ADD COLUMN history_floor_msg_id BIGINT NOT NULL DEFAULT 0;

ALTER TABLE conversation_members
    ADD CONSTRAINT ck_cm_history_floor_nonneg
    CHECK (history_floor_msg_id >= 0);
```

### 5.2 Add the invite table

Append this table to `src/main/resources/schema.sql` after `delivery_tokens` or after `conversations`. It references `conversations` and `users`, so both must already exist.

```sql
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
```

Existing database migration:

```sql
ALTER TABLE conversation_members
    ADD COLUMN history_floor_msg_id BIGINT NOT NULL DEFAULT 0;

ALTER TABLE conversation_members
    ADD CONSTRAINT ck_cm_history_floor_nonneg
    CHECK (history_floor_msg_id >= 0);

CREATE TABLE group_invite_codes ( ... same body ... );
CREATE UNIQUE INDEX ux_group_invite_one_active ...;
CREATE INDEX idx_group_invite_conversation ...;
```

Manual cleanup, safe to run periodically:

```sql
DELETE FROM group_invite_codes
WHERE expires_at < now() - interval '7 days'
   OR (revoked_at IS NOT NULL AND revoked_at < now() - interval '7 days');
```

No automatic cleanup job is added in this scope.

---

## 6. Domain Model and DAO Surface

### 6.1 Models

| Model | Fields | Notes |
|---|---|---|
| `Conversation` (abstract) | `conversationId`, `type`, `encryptedMeta`, `lastMsgId`, `createdAt` | Abstract `getType()`; no plaintext group data |
| `DirectConversation` | extends `Conversation` | `directUserLow`, `directUserHigh` |
| `GroupConversation` | extends `Conversation` | No plaintext name or roster |
| `ConversationMember` | `conversationId`, `userId`, `role`, `joinedAt`, `lastDeliveredMsgId`, `historyFloorMsgId`, `lastReadAt` | Role `OWNER` or `MEMBER` |
| `Message` | `messageId`, `conversationId`, `ciphertext`, `iv`, `messageType`, `clientMsgId`, `createdAt` | No sender field |
| `GroupInviteCode` | `inviteId`, `conversationId`, `createdBy`, `createdAt`, `expiresAt`, `revokedAt` | `codeHash` is not exposed to clients |
| `MessagePage` | `messages`, `nextCursor`, `hasMore` | Service-level result |
| `SendResult` | `message`, `duplicate` | Service-level result |

Classic POJOs with private fields and accessors. No records for API-facing models.

### 6.2 DAO interfaces

```java
interface ConversationDao {
    Conversation insertDirect(long lowUserId, long highUserId);
    GroupConversation insertGroup(String encryptedMeta);
    Optional<Conversation> findById(long conversationId);
    List<Conversation> findByUserId(long userId);
    Optional<Conversation> findDirectByPair(long lowUserId, long highUserId);
    boolean addMember(long conversationId, long userId, String role,
                      long initialCursor, long historyFloorMsgId);
    boolean removeMember(long conversationId, long userId);
    boolean isMember(long conversationId, long userId);
    Optional<ConversationMember> findMember(long conversationId, long userId);
    List<Long> findMemberIds(long conversationId);
    List<ConversationMember> findMembers(long conversationId);
    boolean updateEncryptedMeta(long conversationId, String encryptedMeta);
    long lockAndGetLastMsgId(long conversationId);
    boolean advanceLastMsgId(long conversationId, long messageId);
    boolean deleteById(long conversationId);
}

interface MessageDao {
    Optional<Message> findByClientMsgId(long conversationId, String clientMsgId);
    Optional<Message> insertIfAbsent(Message message);
    List<Message> findAfter(long conversationId, long afterMessageId, int limit);
    boolean advanceCursor(long conversationId, long userId, long messageId);
}

interface GroupInviteCodeDao {
    GroupInviteCode insert(GroupInviteCode invite);
    Optional<GroupInviteCode> findByHash(String codeHash);
    Optional<GroupInviteCode> findActiveByHash(String codeHash);
    boolean revokeActiveByConversation(long conversationId);
    int revokeExpiredOrRevoked(Instant cutoff);
}
```

Rules:

- All SQL uses `PreparedStatement`.
- `insertDirect` is called inside a service transaction that locks both user rows in ascending ID order, then checks `findDirectByPair`, then inserts. The partial unique index is the second guard.
- `insertGroup` and the owner membership insert share one service transaction.
- `addMember` uses `INSERT ... ON CONFLICT (conversation_id, user_id) DO NOTHING` and initializes both the cursor and the history floor in the same statement.
- `removeMember` is a single `DELETE`.
- `lockAndGetLastMsgId` uses `SELECT last_msg_id FROM conversations WHERE conversation_id = ? FOR UPDATE`.
- `insertIfAbsent` uses `INSERT ... ON CONFLICT (conversation_id, client_msg_id) DO NOTHING RETURNING ...`. An empty result means a duplicate; the service then reads the existing row.
- `advanceCursor` uses `UPDATE ... SET last_delivered_msg_id = GREATEST(last_delivered_msg_id, ?)`.
- `findByHash` includes expired and revoked rows so an already-member join can return the conversation. `findActiveByHash` requires `revoked_at IS NULL AND expires_at > now()`.
- DAOs throw `DataAccessException` for unexpected SQL failures.

### 6.3 Service interfaces

```java
interface ConversationService {
    Conversation createDirect(long callerId, long peerId);
    GroupConversation createGroup(long callerId, String encryptedMeta);
    List<Conversation> list(long callerId);
    Conversation get(long callerId, long conversationId);
    void updateMeta(long callerId, long conversationId, String encryptedMeta);
    void leave(long callerId, long conversationId);
    void kick(long callerId, long conversationId, long targetUserId);
    void deleteGroup(long callerId, long conversationId);
}

interface GroupInviteService {
    IssuedInvite mint(long callerId, long conversationId);
    Conversation join(long callerId, String rawCode);
    void revoke(long callerId, long conversationId);
}

interface MessageService {
    SendResult send(long senderId, SendMessageCommand command);
    MessagePage fetch(long userId, long conversationId, Long since, int limit);
    void advanceCursor(long userId, long conversationId, long messageId);
}
```

`ConversationServiceImpl` owns transactions for direct create, group create, kick, leave, delete, and metadata update. `GroupInviteServiceImpl` owns the mint and join transactions. `MessageServiceImpl` owns the send transaction, the fetch read, and the post-response cursor advance.

### 6.4 Events

```java
interface ConversationEventPublisher {
    void conversationChanged(long conversationId, Collection<Long> memberIds, String reason);
    void conversationRemoved(long conversationId, long userId, String reason);
    void conversationDeleted(long conversationId, Collection<Long> memberIds);
}
```

`WsSessionRegistry` implements this interface. A no-op implementation is used in tests. Events are best-effort and are sent after the database commit. They never carry ciphertext, metadata, or keys.

---

## 7. HTTP API

All routes use the existing envelope:

```json
{"success": true, "message": null, "data": {}}
```

All routes require a bearer JWT. They are protected by `AuthFilter` with no new public routes.

### 7.1 Route summary

| Method | Path | Auth | Success | Purpose |
|---|---|---|---:|---|
| `POST` | `/api/conversations/direct` | Bearer | `200` | Create or return the 1:1 conversation |
| `POST` | `/api/conversations/group` | Bearer | `201` | Create a group; caller becomes `OWNER` |
| `GET` | `/api/conversations` | Bearer | `200` | List the caller's conversations |
| `GET` | `/api/conversations/{id}` | Bearer | `200` | Get one conversation the caller belongs to |
| `PUT` | `/api/conversations/{id}/meta` | Bearer | `200` | Owner replaces encrypted group metadata |
| `POST` | `/api/conversations/{id}/invites` | Bearer | `201` | Owner mints the active invite code |
| `DELETE` | `/api/conversations/{id}/invites` | Bearer | `200` | Owner revokes the active invite code |
| `POST` | `/api/conversations/join` | Bearer | `200` | Redeem an invite code |
| `POST` | `/api/conversations/{id}/leave` | Bearer | `200` | Member leaves; owner is rejected |
| `DELETE` | `/api/conversations/{id}/members/{userId}` | Bearer | `200` | Owner kicks a member |
| `DELETE` | `/api/conversations/{id}` | Bearer | `200` | Owner hard-deletes the group |
| `POST` | `/api/messages` | Bearer | `201` | Persist and relay a message |
| `GET` | `/api/messages/{conversationId}` | Bearer | `200` | Fetch undelivered or history |

### 7.2 Conversation response

```json
{
  "conversationId": 12,
  "type": "GROUP",
  "encryptedMeta": "<opaque string or null>",
  "createdAt": "2026-10-28T12:00:00Z",
  "memberIds": [1, 4, 9],
  "myRole": "OWNER",
  "lastMsgId": 87
}
```

- `memberIds` is sorted ascending.
- `myRole` is `OWNER` or `MEMBER`. Direct conversations use `MEMBER`.
- `encryptedMeta` is returned verbatim. It is `null` for `DIRECT`.
- `lastMsgId` is the highest committed message ID, or `0` when empty.

### 7.3 Create direct

```http
POST /api/conversations/direct
Authorization: Bearer <jwt>
Content-Type: application/json

{"peerId": 4}
```

Rules:

- Reject `peerId == callerId` with `400`.
- Unknown or soft-deleted peer returns `404`.
- Lock both user rows in ascending ID order inside one transaction.
- Search for an existing `DIRECT` conversation for the pair.
- Insert the conversation and both memberships if absent.
- Both cursors and history floors start at `0`.
- Repeated calls return the same `conversationId` with `200`.
- Concurrent calls from both users return one conversation. The partial unique index `ux_conversations_direct_pair` is the final guard.
- After a new conversation commits, publish `CONVERSATION_CHANGED` with reason `CREATED` to both users so the peer sees it without polling.

### 7.4 Create group

```http
POST /api/conversations/group
Authorization: Bearer <jwt>
Content-Type: application/json

{"encryptedMeta": "<opaque client-encrypted group metadata>"}
```

Rules:

- `encryptedMeta` is required, non-blank, at most 1 MiB of UTF-8 JSON body total.
- The caller is inserted as `OWNER` in the same transaction.
- The server does not parse the metadata.
- No initial members. Members join through an invite code.
- Response is `201` with `ConversationResponse`.

### 7.5 List and get

`GET /api/conversations` returns only conversations where the caller has a membership row. Sort by `last_msg_id DESC, created_at DESC`.

`GET /api/conversations/{id}` returns `403` when the caller is not a member. A missing conversation returns `404`.

### 7.6 Update group metadata

```http
PUT /api/conversations/{id}/meta
Authorization: Bearer <jwt>
Content-Type: application/json

{"encryptedMeta": "<opaque string>"}
```

- Group only. Direct returns `400`.
- Owner only. Member returns `403`.
- Overwrites the CLOB verbatim. No merge, trim, parse, or normalization.
- After commit, publish `CONVERSATION_CHANGED` with reason `META`.
- Client metadata should include the group name, avatar reference, roster view, and key epoch. The server does not inspect it.

### 7.7 Mint invite

```http
POST /api/conversations/{id}/invites
Authorization: Bearer <jwt>
```

Response `201`, `Cache-Control: no-store`:

```json
{
  "inviteId": 33,
  "code": "K7QM-3XZP-9TRA",
  "expiresAt": "2026-10-29T12:00:00Z"
}
```

Rules:

- Group only. Direct returns `400`.
- Owner only. Member returns `403`.
- One active code per group. In one transaction: lock the conversation row, revoke every active code for the group, insert the new hash.
- Generate 12 Crockford Base32 characters from `SecureRandom`, using the alphabet `0123456789ABCDEFGHJKMNPQRSTVWXYZ`.
- Normalize: uppercase, strip hyphens and whitespace. Hash the normalized string with SHA-256 and store lowercase hex.
- Return the raw code exactly once. Never store or log it.
- Default TTL: `KIWI_INVITE_TTL_MIN`, default `1440` minutes.
- Response must set `Cache-Control: no-store`.

### 7.8 Revoke invite

```http
DELETE /api/conversations/{id}/invites
Authorization: Bearer <jwt>
```

- Owner only.
- Sets `revoked_at = now()` for all active rows of the group.
- Idempotent: revoking when no active code exists returns `200`.
- After commit, publish `CONVERSATION_CHANGED` with reason `INVITE_REVOKED`.

### 7.9 Join with code

```http
POST /api/conversations/join
Authorization: Bearer <jwt>
Content-Type: application/json

{"code": "K7QM-3XZP-9TRA"}
```

Rules:

- Normalize and hash the submitted code.
- Look up the code row by hash, including expired and revoked rows.
- If no row exists, return `404`.
- If the caller is already a member of that conversation, return the existing conversation with `200`. This makes retry idempotent even after the code expires or rotates.
- If the caller is not a member, require an active row: `revoked_at IS NULL AND expires_at > now()`. Otherwise return `404` with a generic message.
- Lock the conversation row.
- Insert a `MEMBER` row with `last_delivered_msg_id = history_floor_msg_id = conversations.last_msg_id`.
- Return `ConversationResponse` with `200`.
- After commit, publish `CONVERSATION_CHANGED` with reason `MEMBER_JOINED` to all current members.
- The new member cannot decrypt older messages. The server does not return history.
- The owner or another member later sends a welcome `SENDER_KEY_DIST` containing the current group key. Until then, the new client sees the conversation but cannot decrypt `encryptedMeta`.

### 7.10 Leave

```http
POST /api/conversations/{id}/leave
Authorization: Bearer <jwt>
```

- `DIRECT` returns `400`.
- Owner returns `403` with a message that the owner must delete the group.
- Non-member returns `403`.
- Deletes the caller's membership row.
- Response `200`: `{"conversationId": 12, "left": true}`.
- After commit, publish `CONVERSATION_CHANGED` with reason `MEMBER_LEFT` to remaining members and `CONVERSATION_REMOVED` to the caller.
- The leaving client should send its encrypted `GROUP_EVENT` before calling this endpoint. If it cannot, remaining clients detect the roster change through the next list/get poll.

### 7.11 Kick

```http
DELETE /api/conversations/{id}/members/{userId}
Authorization: Bearer <jwt>
```

- Group only. Direct returns `400`.
- Owner only. Member returns `403`.
- Target must be a current member. Missing target returns `404`.
- Target cannot be the owner. Returns `400`.
- In one transaction: delete the target's membership row and revoke the group's active invite. The kicked member knows the current code and must not be able to rejoin with it.
- After commit:
  - Publish `CONVERSATION_CHANGED` with reason `MEMBER_KICKED` to remaining members.
  - Publish `CONVERSATION_CHANGED` with reason `INVITE_REVOKED` if a code was revoked.
  - Publish `CONVERSATION_REMOVED` with reason `KICKED` to the target's online sessions.
- Response `200`: `{"conversationId": 12, "memberIds": [1, 9], "inviteRevoked": true}`.
- The owner client then sends the encrypted `GROUP_EVENT` and the rotated `SENDER_KEY_DIST` to the remaining members. The owner must mint a new invite if the group should stay joinable.
- The target's next HTTP request returns `403` because the membership row is gone. WebSocket `MESSAGE` from the target is rejected with `ERROR` and `403` semantics.

### 7.12 Delete group

```http
DELETE /api/conversations/{id}
Authorization: Bearer <jwt>
```

- Group only. Direct returns `400`.
- Owner only. Member returns `403`.
- Load the member IDs before deletion.
- Delete the `conversations` row. Cascades remove `conversation_members`, `messages`, and `group_invite_codes`.
- After commit, publish `CONVERSATION_DELETED` to every former member.
- Response `200`: `{"conversationId": 12, "deleted": true}`.
- A second call returns `404`.

### 7.13 Send message

```http
POST /api/messages
Authorization: Bearer <jwt>
Content-Type: application/json

{
  "conversationId": 12,
  "ciphertext": "<opaque>",
  "iv": "<opaque>",
  "messageType": "TEXT",
  "clientMsgId": "c0ffee00-0000-4000-8000-000000000001"
}
```

Response `201`:

```json
{
  "messageId": 91,
  "clientMsgId": "c0ffee00-0000-4000-8000-000000000001",
  "createdAt": "2026-10-28T12:00:00Z",
  "duplicate": false
}
```

Rules:

- Membership is required. Non-member returns `403`.
- `conversationId` must be positive and exist.
- `ciphertext` required, non-blank, at most 1,000,000 characters.
- `iv` required, non-blank, at most 64 characters (schema limit).
- `clientMsgId` required, 1–64 characters.
- `messageType` must be exactly `TEXT`, `FILE_KEY`, or `SENDER_KEY_DIST`.
- The server never decodes, decrypts, trims, or validates the content.
- In one transaction: lock the conversation row, confirm membership, insert with `ON CONFLICT DO NOTHING`, update `last_msg_id` only when a row was inserted.
- On a duplicate `(conversation_id, client_msg_id)`, return the existing row with `duplicate: true`. Do not insert and do not re-push.
- After commit, push `MESSAGE` to member sockets, skipping only the originating WebSocket socket. For an HTTP send, all member sockets receive it, including the sender's; clients deduplicate by `clientMsgId`.
- Return the ACK-style response to the caller after the commit.

### 7.14 Fetch messages

```http
GET /api/messages/{conversationId}?since=87&limit=100
Authorization: Bearer <jwt>
```

Response `200`:

```json
{
  "messages": [
    {
      "messageId": 88,
      "conversationId": 12,
      "ciphertext": "<opaque>",
      "iv": "<opaque>",
      "messageType": "TEXT",
      "clientMsgId": "c0ffee00-0000-4000-8000-000000000002",
      "createdAt": "2026-10-28T12:00:01Z"
    }
  ],
  "nextCursor": 88,
  "hasMore": false
}
```

Rules:

- Membership is required. Non-member returns `403`.
- `limit` default `100`, minimum `1`, maximum `500`. Invalid values return `400`.
- Without `since`: use the caller's `last_delivered_msg_id`.
- With `since`: use the supplied value, exclusive. It may be lower than the caller's cursor for deliberate history reads, but never lower than `history_floor_msg_id`.
- Compute `effectiveCursor = GREATEST(requestedSinceOrCursor, history_floor_msg_id)`. A new member with floor `87` cannot fetch messages `1..87` even with `?since=0`.
- Query `message_id > effectiveCursor ORDER BY message_id ASC LIMIT limit + 1`.
- `hasMore` is true when the extra row exists; do not return it.
- Do not advance the cursor in the read transaction.
- After the servlet writes and flushes the `200` response, call `MessageService.advanceCursor(userId, conversationId, maxReturnedMessageId)`. The update is `GREATEST(last_delivered_msg_id, ?)`.
- If the response write fails, the cursor is not advanced. If the cursor update fails after a successful response, the next fetch returns duplicates; clients deduplicate. This is at-least-once.
- There is no sender attribution. The caller's own messages are included. Clients deduplicate by `messageId` and by their own `clientMsgId`.
- `nextCursor` is the highest returned message ID, or the effective cursor when the page is empty.
- Multi-tab clients should send their own local `since`; the server cursor is per user, not per tab.
- Messages are never expired. Only group deletion removes them.

---

## 8. WebSocket Protocol

### 8.1 Endpoint and handshake

```text
ws://<host>:<port>/ws?token=<jwt>
```

- `WsServlet` is mapped to `/ws`.
- Jetty WebSocket upgrade is configured with `JettyWebSocketServletContainerInitializer` and the `ee10` WebSocket artifact already in `build.gradle`.
- The `WebSocketCreator` reads `token` from the query string.
- Verify with `AuthService.authenticate(token)`. This checks the JWT, the `auth_sessions` row, and the user's soft-delete state.
- Missing, invalid, expired, or revoked token: reject the upgrade or close with `1008`. Do not create a session.
- Never log the query string, token, or cookie headers.
- Register the session only after successful authentication.

### 8.2 Envelope

One JSON object per text frame. Fields are omitted when not applicable.

| Field | Type | Direction | Notes |
|---|---|---|---|
| `type` | string | both | Event type |
| `conversationId` | number | both | Conversation |
| `messageId` | number | server | Persisted message ID |
| `clientMsgId` | string | both | Client-generated ID |
| `ciphertext` | string | both | Opaque |
| `iv` | string | both | Opaque |
| `messageType` | string | both | `TEXT`, `FILE_KEY`, `SENDER_KEY_DIST` |
| `createdAt` | string | server | ISO-8601 UTC |
| `duplicate` | boolean | server | ACK only |
| `error` | string | server | Generic message |
| `reason` | string | server | Event reason |
| `memberIds` | number[] | server | Event hint |

There is no `senderId`. Sender identity is inside the decrypted ciphertext. The server transiently knows the authenticated submitting account for membership and push, but never stores or returns sender attribution.

### 8.3 Client to server

`PING`:

```json
{"type":"PING"}
```

`MESSAGE`:

```json
{
  "type": "MESSAGE",
  "conversationId": 12,
  "ciphertext": "<opaque>",
  "iv": "<opaque>",
  "messageType": "TEXT",
  "clientMsgId": "c0ffee00-0000-4000-8000-000000000003"
}
```

- `MESSAGE` calls the same `MessageService.send` as HTTP.
- Membership is checked on every send. A removed member gets `ERROR` and the message is not persisted.
- On success, the sender receives `ACK`.
- On duplicate, the sender receives `ACK` with the existing `messageId` and `duplicate: true`.
- Any other type returns `ERROR`.

### 8.4 Server to client

- `PONG`: reply to `PING`.
- `MESSAGE`: a persisted message pushed to an online member. Same opaque fields as the sender submitted, plus `messageId` and `createdAt`.
- `ACK`: sent to the originating session after commit.
- `ERROR`: `{"type":"ERROR","error":"...","clientMsgId":"..."}`; `clientMsgId` is present when known.
- `CONVERSATION_CHANGED`: `conversationId`, `memberIds`, `reason` (`CREATED`, `MEMBER_JOINED`, `MEMBER_LEFT`, `MEMBER_KICKED`, `META`, `INVITE_REVOKED`). This is a nudge to refetch the conversation and rotate keys when needed. It carries no content.
- `CONVERSATION_REMOVED`: `conversationId`, `reason` (`KICKED`, `LEFT`). Sent to the removed/leaving user.
- `CONVERSATION_DELETED`: `conversationId`. Sent to all former members after a hard delete.

### 8.5 Registry and delivery

```java
final class WsSessionRegistry implements ConversationEventPublisher, AuthSessionListener {
    ConcurrentHashMap<Long, Set<WsSession>> sessionsByUser;
    ConcurrentHashMap<Long, Set<WsSession>> sessionsBySessionId;
    void register(WsSession session);
    void unregister(WsSession session);
    void publishMessage(long conversationId, Collection<Long> memberIds,
                        UUID senderSessionId, WsEnvelope envelope);
    void closeSession(UUID sessionId, int statusCode);
    void closeAll();
}
```

- Each `WsSession` stores the `WebSocket` session, `userId`, `sessionId`, `expiresAt`, and a send lock.
- `publishMessage` iterates member IDs and sends to each registered session. It skips only the socket that submitted the message (`senderSessionId`), not every socket of the sender. This keeps multiple tabs in sync; the sending tab deduplicates by `clientMsgId`.
- For an HTTP send there is no originating socket, so all member sockets receive the push, including the sender's. Clients deduplicate.
- Sends are serialized per session to preserve order.
- A failed send is logged without payload and the dead session is unregistered.
- Push is best-effort. If a recipient is offline or the send fails, the message stays in the database and is returned by the next HTTP fetch.
- Push does not advance `last_delivered_msg_id`.
- A user may have several sockets for one active session (for example, two browser tabs). All receive pushes. The auth model still allows only one active session token per user.
- Because the cursor is per user, not per tab, clients that need independent tab catch-up must pass their own `since` values.

### 8.6 Session revocation

Add a listener interface so login/logout can close sockets:

```java
interface AuthSessionListener {
    void onSessionRevoked(long userId, UUID sessionId);
}
```

- `AuthServiceImpl` accepts an optional listener. The existing constructor remains for tests and defaults to a no-op.
- After a successful login commits and revokes the old session, call `onSessionRevoked(oldUserId, oldSessionId)`.
- After logout commits, call `onSessionRevoked(userId, sessionId)`.
- `WsSessionRegistry` closes matching sockets with `1008`.
- A listener failure is logged and does not fail login or logout.
- Add `Instant expiresAt` to `AuthenticatedUser`, populated from the parsed JWT/session. Keep a three-argument constructor for existing tests.
- On register, schedule a close at `expiresAt` using a single-threaded daemon `ScheduledExecutorService` in the registry. On unregister, cancel the task.
- On every inbound `MESSAGE`, re-authenticate the stored token before persisting. This catches manual session revocation and clock skew even if the scheduled close is late. PING-only sockets are still bounded by the scheduled close.

### 8.7 Limits and keepalive

- Maximum text frame: 1 MiB, matching the JSON body limit.
- Jetty idle timeout: 60 seconds.
- Clients send `PING` every 30 seconds. The server replies `PONG`.
- The server does not implement protocol-level ping.
- An invalid envelope is answered with `ERROR`; it does not close the socket unless the frame is over the limit or malformed repeatedly.
- On close/error, unregister the session and remove empty sets.

---

## 9. Client Crypto Contract — Server-Visible Boundary Only

The server does not implement any of this. It is recorded so the server API and relay shape are sufficient.

### 9.1 Direct conversations

- Use X3DH with the peer's signed pre-key from `/api/keys/bundle/{userId}`.
- Encrypt each message with the pairwise session.
- Send as `TEXT`, `FILE_KEY`, or `SENDER_KEY_DIST` as needed.
- The server only sees opaque strings.

### 9.2 Group conversations

- A group has a shared group key `K_epoch`.
- `encrypted_meta` is encrypted with `K_epoch` and contains at least: group name, avatar reference, roster view, owner ID, and `epoch`.
- The owner generates `K_epoch` and rotates it on removal.
- The group key is wrapped per member using that member's pairwise X3DH session.
- A `SENDER_KEY_DIST` payload is client-defined. A suggested shape, opaque to the server:

```json
{
  "purpose": "GROUP_KEY",
  "epoch": 3,
  "wrappedKeys": {
    "4": "<ciphertext for user 4>",
    "9": "<ciphertext for user 9>"
  }
}
```

- `SENDER_KEY_DIST` is sent to all current members as one message. Each client decrypts only its own entry.
- The server never parses `purpose`, `epoch`, `wrappedKeys`, or the wrapped values.

### 9.3 Join

- The new member redeems the code and gets `conversationId` and `memberIds`.
- The owner (or any current member) detects the new member through `CONVERSATION_CHANGED` or the 60-second conversation poll.
- A current member sends a `SENDER_KEY_DIST` welcome containing the current `K_epoch` wrapped to the new member.
- The new member fetches the conversation and decrypts `encrypted_meta` with `K_epoch`.
- No history is sent. The new member's cursor and history floor start at `last_msg_id` at join time.

### 9.4 Removal

- Kick: server removes membership first. Owner client sends `GROUP_EVENT` (`MEMBER_KICKED`) and a new `SENDER_KEY_DIST` with `epoch + 1` wrapped only to remaining members. It also updates `encrypted_meta` with the new epoch and roster.
- Leave: leaving client sends `GROUP_EVENT` (`MEMBER_LEFT`) before calling leave. Owner rotates when it observes the roster change.
- Removed member keeps old ciphertext already on its device. The server cannot erase it. The new epoch prevents reading new messages.
- If the owner does not rotate promptly, remaining members may still send under the old epoch. This is the documented MVP window.

### 9.5 Delete

- Server hard-deletes rows and pushes `CONVERSATION_DELETED`.
- Clients drop local conversation state and keys.
- No encrypted event is needed because the server-owned data is already gone.

---

## 10. Flows

### 10.1 Alice creates a group

```text
POST /api/conversations/group {encryptedMeta}
  -> AuthFilter sets authUserId
  -> ConversationService.createGroup
       transaction:
         INSERT conversations(type='GROUP', encrypted_meta=?, last_msg_id=0)
         INSERT conversation_members(OWNER, cursor=0, history_floor=0)
       commit
  -> ConversationResponse 201
```

### 10.2 Alice mints an invite

```text
POST /api/conversations/{id}/invites
  -> owner check (conversation_members.role = 'OWNER')
  -> generate 12-char code, normalize, SHA-256
  -> transaction:
       lock conversation row
       UPDATE active invites SET revoked_at = now()
       INSERT group_invite_codes(code_hash, expires_at)
     commit
  -> 201 {inviteId, code, expiresAt}, Cache-Control: no-store
```

### 10.3 Bob joins

```text
POST /api/conversations/join {code}
  -> normalize, hash
  -> SELECT invite by hash (include expired/revoked)
  -> 404 if no row
  -> if caller already member: return existing ConversationResponse
  -> if invite inactive: 404
  -> transaction:
       lock conversation row
       INSERT conversation_members(
         MEMBER,
         cursor = conversations.last_msg_id,
         history_floor = conversations.last_msg_id
       )
     commit
  -> publish CONVERSATION_CHANGED(MEMBER_JOINED)
  -> 200 ConversationResponse
```

### 10.4 Alice kicks Bob

```text
DELETE /api/conversations/{id}/members/{bobId}
  -> owner check
  -> target is a member and not owner
  -> transaction:
       DELETE membership row
       revoke active group invite
     commit
  -> publish CONVERSATION_CHANGED(MEMBER_KICKED) and (INVITE_REVOKED) to remaining
  -> publish CONVERSATION_REMOVED(KICKED) to Bob
  -> Alice client sends GROUP_EVENT + rotated SENDER_KEY_DIST
  -> Bob's next HTTP/WS send or fetch: 403
  -> Bob cannot rejoin with the old code
```

### 10.5 Bob leaves

```text
Bob client (best effort): send GROUP_EVENT(MEMBER_LEFT)
POST /api/conversations/{id}/leave
  -> member check; owner rejected
  -> transaction: DELETE own membership row
  -> commit
  -> publish CONVERSATION_CHANGED(MEMBER_LEFT) to remaining
  -> publish CONVERSATION_REMOVED(LEFT) to Bob
  -> Alice rotates on next roster observation
```

### 10.6 Alice deletes the group

```text
DELETE /api/conversations/{id}
  -> owner check
  -> read memberIds
  -> transaction: DELETE conversations row
       cascade: conversation_members, messages, group_invite_codes
  -> commit
  -> publish CONVERSATION_DELETED to all former members
  -> 200
```

### 10.7 Send a message

```text
HTTP POST /api/messages or WS MESSAGE
  -> membership check
  -> transaction:
       lock conversation row
       INSERT message ON CONFLICT (conversation_id, client_msg_id) DO NOTHING
       if inserted: UPDATE conversations.last_msg_id = message_id
     commit
  -> if inserted: push MESSAGE to member sockets, skipping only the originating WS socket
  -> ACK / HTTP 201 (duplicate=false)
  -> if duplicate: ACK with existing messageId (duplicate=true), no push
```

### 10.8 Fetch messages

```text
GET /api/messages/{id}?since=&limit=
  -> membership check
  -> read member row
  -> cursor = GREATEST(
       since != null ? since : last_delivered_msg_id,
       history_floor_msg_id
     )
  -> SELECT messages > cursor ORDER BY id ASC LIMIT limit+1
  -> write and flush 200 {messages, nextCursor, hasMore}
  -> after successful write:
       UPDATE last_delivered_msg_id = GREATEST(last_delivered_msg_id, maxReturned)
  -> if the write failed: do not advance
```

### 10.9 Connect WebSocket

```text
WS /ws?token=<jwt>
  -> parse and verify JWT + auth_sessions row
  -> reject/close 1008 on failure
  -> register socket under userId, sessionId; schedule close at expiresAt
  -> on PING: PONG
  -> on MESSAGE: re-authenticate session; MessageService.send; ACK or ERROR
  -> on close/expiry: unregister and cancel the close task
```

---

## 11. Security Invariants

These must hold and must be checked in review and tests.

1. **Blind relay.** No class under `service/`, `http/`, `ws/`, or `dao/` imports `Cipher`, `Signature`, `KeyFactory`, or parses key material. The only allowed `MessageDigest` users are `delivery/TokenHasher` and the new invite-code hasher.
2. **Opaque fields.** `ciphertext`, `iv`, and `encrypted_meta` are stored and returned byte-for-byte. No trim, Base64 decode, JSON parse, normalization, or newline rewrite.
3. **No stored sender attribution.** The server transiently knows the authenticated submitter for membership and push, but never writes or returns a sender link. WebSocket skips only the originating socket; HTTP history includes the caller's own messages and clients deduplicate. Sealed sender is out of scope.
4. **No plaintext group data.** Group name, avatar, roster, epoch, and keys live only inside client ciphertext.
5. **Server-side membership is authoritative.** Every send, fetch, and WebSocket message checks `conversation_members`. A removed member is rejected even if the client still holds old keys.
6. **Owner rules are server-enforced.** Mint/revoke invite, update metadata, kick, and delete require `role = 'OWNER'`.
7. **Kick revokes the active invite.** The kick transaction deletes the membership and revokes the code, so the kicked member cannot rejoin with it.
8. **Invite codes are hashed.** Only lowercase SHA-256 hex is stored. Raw codes are returned once and never logged. Codes are sent in a JSON body, not a URL.
9. **Invite codes are high-entropy and expiring.** 12 Crockford Base32 characters, default 24-hour TTL, revocable, one active per group.
10. **No group key on the server.** The server relays `SENDER_KEY_DIST` without reading it.
11. **New members get no history.** Both `last_delivered_msg_id` and `history_floor_msg_id` are set to `last_msg_id` in the same transaction as the membership insert. Fetch clamps `since` to the floor.
12. **Hard delete is complete.** `ON DELETE CASCADE` removes memberships, messages, and invites.
13. **No sensitive logs.** Never log JWTs, query strings, invite codes, hashes, ciphertext, IVs, encrypted metadata, group keys, or service-role secrets. Log IDs, sizes, and statuses only.
14. **WebSocket auth is fail-closed.** Missing or invalid token closes with `1008`; no session is registered.
15. **Revoked and expired sessions close sockets.** Login/logout revokes the session and closes matching WebSocket connections. Every socket is scheduled to close at its session expiry and re-authenticates before accepting a `MESSAGE`.
16. **Generic errors.** No SQL text, stack traces, storage details, or membership history in responses.
17. **No server-side crypto for content.** Only JWT HMAC and token/code hashing are allowed.

`SecurityInvariantTest` must be updated to allow the invite-code hasher and to scan the new packages.

---

## 12. Code Layout

```text
src/main/java/com/kiwi/server/
├── Main.java                              # wire DAOs -> services -> HTTP/WS
├── config/
│   └── AppConfig.java                     # add KIWI_INVITE_TTL_MIN
├── model/
│   ├── Conversation.java                  # abstract
│   ├── DirectConversation.java
│   ├── GroupConversation.java
│   ├── ConversationMember.java
│   ├── Message.java
│   ├── MessagePage.java
│   ├── SendResult.java
│   └── GroupInviteCode.java
├── dao/
│   ├── ConversationDao.java
│   ├── ConversationDaoImpl.java
│   ├── MessageDao.java
│   ├── MessageDaoImpl.java
│   ├── GroupInviteCodeDao.java
│   └── GroupInviteCodeDaoImpl.java
├── service/
│   ├── ConversationService.java
│   ├── ConversationServiceImpl.java
│   ├── MessageService.java
│   ├── MessageServiceImpl.java
│   ├── ConversationEventPublisher.java
│   └── NoopConversationEventPublisher.java
├── invite/
│   ├── GroupInviteService.java
│   ├── GroupInviteServiceImpl.java
│   ├── IssuedInvite.java
│   └── InviteCodeGenerator.java
├── dto/
│   ├── DirectConversationRequest.java
│   ├── GroupConversationRequest.java
│   ├── ConversationResponse.java
│   ├── UpdateMetaRequest.java
│   ├── JoinConversationRequest.java
│   ├── InviteResponse.java
│   ├── SendMessageRequest.java
│   ├── SendMessageResponse.java
│   ├── MessageResponse.java
│   ├── MessagePageResponse.java
│   └── WsEnvelope.java
├── view/
│   ├── ConversationViewMapper.java
│   └── MessageViewMapper.java
├── http/
│   ├── ConversationServlet.java
│   └── MessageServlet.java
├── auth/
│   └── AuthSessionListener.java          # auth owns the interface; ws implements it
├── ws/
│   ├── WsServlet.java
│   ├── ChatWebSocket.java
│   ├── WsSession.java
│   └── WsSessionRegistry.java
└── util/
    └── HttpUtil.java                      # add query-int parsing if useful
```

`Main` remains the only composition root. Servlets depend on service interfaces. Services depend on DAO interfaces. `WsSessionRegistry` is constructed before `AuthService` or wired through a setter so the auth listener is available.

`AuthServiceImpl` keeps its existing constructor and adds an overload or setter for `AuthSessionListener`. Existing tests must keep compiling.

`WebSocketServlet.java` is replaced or renamed. The new `WsServlet` handles upgrades; a plain HTTP `GET /ws` returns `426 Upgrade Required`.

---

## 13. Implementation Stages

Do not start a stage until the previous gate passes.

Progress:

- [x] Stage 0 - Schema and contract
- [x] Stage 1 - Conversation core
- [x] Stage 2 - Invites and group lifecycle
- [x] Stage 3 - Messages over HTTP
- [x] Stage 4 - WebSocket
- [x] Stage 5 - Hardening and acceptance

### Stage 0 — Schema and contract

**Deliverables**

- Add `conversation_members.history_floor_msg_id` to `schema.sql`.
- Add `group_invite_codes` to `schema.sql`.
- Add the migration SQL to this document.
- Add `KIWI_INVITE_TTL_MIN` to `AppConfig`, default `1440`, positive validation.
- No behavior changes.

**Gate**

- `schema.sql` applies to a fresh PostgreSQL database.
- The migration applies to the existing test database.
- `.\gradlew.bat test` still passes.
- No production route is live yet.

### Stage 1 — Conversation core

**Deliverables**

- `Conversation`, `DirectConversation`, `GroupConversation`, `ConversationMember`.
- `ConversationDao` / `ConversationDaoImpl`.
- `ConversationService` / `ConversationServiceImpl`.
- Direct create, group create, list, get, update metadata.
- `ConversationServlet`, DTOs, mapper.
- `Main` wiring.
- Unit and PostgreSQL integration tests.

**Gate**

- Direct create called twice returns the same ID.
- Concurrent direct create from both peers creates one row.
- Group create makes the caller `OWNER`.
- Group `encryptedMeta` returns byte-for-byte.
- Non-member get returns `403`.
- Member metadata update returns `403`.
- `findById` returns the correct subclass (`instanceof` assertion).
- No content crypto imports.

### Stage 2 — Invites and group lifecycle

**Deliverables**

- `GroupInviteCode`, DAO, `InviteCodeGenerator`, `GroupInviteService`.
- Mint, revoke, join.
- Leave, kick, delete.
- `ConversationEventPublisher` and no-op implementation.
- Tests for expiry, revoke, multi-use, owner-only, concurrency.

**Gate**

- Owner mints a code; member cannot.
- Code is returned once and only a 64-character lowercase hash is stored.
- The same code admits Bob and Charlie.
- Expired and revoked codes return `404`.
- Minting a second code revokes the first.
- Join initializes both the cursor and the history floor to `last_msg_id`.
- Already-member join is idempotent, including after the code expires or is replaced.
- Member leave succeeds; owner leave returns `403`.
- Owner kick succeeds; member kick returns `403`; kicking the owner returns `400`.
- Kick revokes the active invite, and the kicked user cannot rejoin with it.
- Owner delete removes the conversation, memberships, messages, and invites.
- Non-owner delete returns `403`.

### Stage 3 — Messages over HTTP

**Deliverables**

- `Message`, `MessageDao`, `MessageService`.
- Send and fetch endpoints.
- Dedup and cursor logic.
- DTOs and mapper.

**Gate**

- Send persists exact `ciphertext` and `iv`.
- Duplicate `clientMsgId` returns the same `messageId` and one row.
- Non-member send/fetch returns `403`.
- A sends 100 messages; B fetches all 100 in order; the second fetch returns none.
- Group A/B/C: B fetches and consumes; C still receives the messages on its first fetch.
- New member fetch with `?since=0` returns no messages below `history_floor_msg_id`.
- Cursor advances only after a successful response write.
- Cursor never goes backwards.
- History includes the caller's own messages, and clients can dedup by `messageId`.
- `limit` defaults and bounds are enforced.

### Stage 4 — WebSocket

**Deliverables**

- `WsServlet`, `ChatWebSocket`, `WsSession`, `WsSessionRegistry`.
- Envelope DTO.
- Query-token authentication.
- `PING`/`PONG`, `MESSAGE`, `ACK`, `ERROR`.
- Online push and conversation events.
- `AuthSessionListener` wiring for login/logout revocation.
- `Main` mapping for `/ws`.

**Gate**

- Missing/invalid token closes with `1008`.
- Valid token connects and registers.
- A and B online: A sends `MESSAGE`; B receives identical `ciphertext` and `iv`; A receives `ACK`.
- Duplicate `clientMsgId` over WS returns the existing ID in `ACK`.
- Removed member cannot send over WS.
- Push failure does not lose the message; HTTP fetch still returns it.
- `PING` returns `PONG`.
- Login from a second installation closes the old WebSocket with `1008`.
- Logout closes the current WebSocket.
- A socket closes at session expiry without client action.
- A WS `MESSAGE` with a manually revoked session is rejected after re-authentication.
- No ciphertext or token in logs.

### Stage 5 — Hardening and acceptance

**Deliverables**

- Update `docs/auth/README.md` to remove "WebSocket authentication" from out-of-scope and link this plan.
- Add a feature README or appendix with the endpoint and WS examples.
- Update `SecurityInvariantTest`.
- Full PostgreSQL acceptance run.
- Manual smoke flow.

**Gate**

- `.\gradlew.bat clean test` passes.
- Integration tests run against real PostgreSQL, not skipped.
- All acceptance criteria in §14 pass.
- No raw invite code, ciphertext, IV, group key, or JWT in logs.

---

## 14. Test Matrix and Acceptance Criteria

### 14.1 Test matrix

| Area | No DB | PostgreSQL | Notes |
|---|---:|---:|---|
| Direct create idempotency | No | Yes | Repeat and concurrent |
| Group create and owner role | No | Yes | Transaction and role |
| Conversation subclass mapping | Yes | Yes | `instanceof` |
| Metadata byte equality | No | Yes | No trim |
| Invite code format and hash | Yes | No | 12 chars, 64-char hex |
| Invite mint owner-only | Yes | Yes | Member `403` |
| Invite join multi-use | No | Yes | Bob and Charlie |
| Invite expiry and revoke | No | Yes | `404` |
| Invite concurrency | No | Yes | One active per group |
| Already-member join after expiry | No | Yes | Idempotent |
| Leave and kick rules | No | Yes | Owner/member matrix |
| Kick revokes invite | No | Yes | Kicked user cannot rejoin |
| Delete cascade | No | Yes | Conversation, members, messages, invites |
| Message dedup | No | Yes | Unique index |
| Message cursor | No | Yes | A/B/C group |
| History floor | No | Yes | `since=0` cannot bypass |
| Cursor after failed response | No | Yes | No advance on write failure |
| 100 offline messages | No | Yes | Acceptance |
| WS auth | Yes | Yes | `1008` |
| WS relay equality | Yes | Yes | Exact strings |
| WS session revocation | Yes | Yes | Login/logout closes socket |
| WS session expiry | Yes | Yes | Scheduled close |
| WS multi-tab push | Yes | Yes | Skip originating socket only |
| WS push failure fallback | Yes | Yes | Fetch still works |
| Security scan | Yes | No | No content crypto |

Integration tests read:

- `KIWI_TEST_DB_URL`
- `KIWI_TEST_DB_USER`
- `KIWI_TEST_DB_PASSWORD`

They use a dedicated test database or schema and clean up their own rows. When the variables are absent, tests skip with an explicit message. The final acceptance run must use real PostgreSQL.

### 14.2 Acceptance criteria

1. Direct create is idempotent, including concurrent calls from both peers.
2. Group create returns the caller as `OWNER`; `encryptedMeta` is byte-for-byte identical to the submitted value.
3. Only the owner can mint/revoke invites, kick, update metadata, and delete.
4. A 12-character invite code admits multiple users until expiry or revocation; only its SHA-256 hash is stored.
5. A new member's cursor and history floor start at `last_msg_id`; `?since=0` does not return old history.
6. A member can leave; the owner cannot leave.
7. Owner kick removes the membership and revokes the active invite; the target's next send/fetch returns `403` and the old code cannot rejoin.
8. Owner delete hard-deletes the conversation and all related memberships, messages, and invites.
9. A sends 100 messages while B is offline; B's first fetch returns all 100; the second returns none. A dropped response does not advance the cursor.
10. In a group of A/B/C, B fetching does not consume C's messages.
11. Duplicate `clientMsgId` returns the original `messageId` and creates one row.
12. Two WebSocket clients receive identical `ciphertext`/`iv`; the sender receives `ACK`.
13. Invalid WebSocket token closes with `1008`.
14. A revoked session's WebSocket closes with `1008`.
15. A socket closes at session expiry without client action.
16. Push failure does not lose a message; HTTP fetch returns it.
17. No server code parses or decrypts message content, metadata, or group keys.
18. No raw invite code, JWT, ciphertext, IV, or group key appears in logs.
19. `.\gradlew.bat clean test` passes with PostgreSQL integration tests enabled.
20. The manual smoke flow succeeds.

---

## 15. Manual Smoke Flow

Register and log in three users first. Use the token from each login.

```powershell
# Alice creates a group
curl.exe -i -X POST http://localhost:8080/api/conversations/group `
  -H "Authorization: Bearer <alice-jwt>" `
  -H "Content-Type: application/json" `
  -d '{"encryptedMeta":"opaque-group-meta"}'

# Alice mints an invite
curl.exe -i -X POST http://localhost:8080/api/conversations/1/invites `
  -H "Authorization: Bearer <alice-jwt>"

# Bob joins
curl.exe -i -X POST http://localhost:8080/api/conversations/join `
  -H "Authorization: Bearer <bob-jwt>" `
  -H "Content-Type: application/json" `
  -d '{"code":"<code>"}'

# Bob sends a message
curl.exe -i -X POST http://localhost:8080/api/messages `
  -H "Authorization: Bearer <bob-jwt>" `
  -H "Content-Type: application/json" `
  -d '{"conversationId":1,"ciphertext":"opaque","iv":"b64iv","messageType":"TEXT","clientMsgId":"bob-1"}'

# Alice fetches
curl.exe -i "http://localhost:8080/api/messages/1?limit=100" `
  -H "Authorization: Bearer <alice-jwt>"

# Alice kicks Bob
curl.exe -i -X DELETE http://localhost:8080/api/conversations/1/members/2 `
  -H "Authorization: Bearer <alice-jwt>"

# Bob is now rejected
curl.exe -i "http://localhost:8080/api/messages/1" `
  -H "Authorization: Bearer <bob-jwt>"

# Alice deletes the group
curl.exe -i -X DELETE http://localhost:8080/api/conversations/1 `
  -H "Authorization: Bearer <alice-jwt>"
```

WebSocket smoke test requires a client that can set the query token. Confirm:

- `PING` returns `PONG`.
- A `MESSAGE` produces `ACK` for the sender and `MESSAGE` for the peer.
- Removing the member stops delivery and rejects the next message.

---

## 16. Out of Scope and Known Gaps

- No rate limiting on invite redemption or message send. Production blocker.
- No automatic cleanup of expired invite rows.
- No ownership transfer. Owner must delete instead of leaving.
- No direct-conversation deletion or leave.
- No message edit, delete, reactions, read receipts, typing, presence, or calls.
- No multi-device support. One active session per user.
- No server-side key verification. The client verifies signatures and key wrappers.
- No guarantee that the owner rotates the group key immediately after a leave while the owner is offline. The window is documented.
- No server-enforced "last owner" protection because there is only one owner and the owner cannot leave.
- No protection against a removed member retaining old ciphertext already on its device. This is inherent to E2EE.
- No invite code in a URL path. Clients may render a deep link, but redemption posts the code in a body.
- No WebSocket message replay after reconnect. HTTP fetch is the recovery path.
- No WebSocket compression, binary frames, or protocol-level ping.
- No group metadata history or version number. Clients poll and compare `memberIds`.

---

## 17. Calls Made in This Plan

These are decisions I made where the conversation did not specify a detail. Check them while reading.

1. Unified `/api/conversations` routes instead of `/api/group`.
2. One active invite per group. Minting replaces the previous code.
3. 12-character Crockford Base32 code, 24-hour default TTL, JSON body redemption.
4. Owner cannot leave; owner must delete the group.
5. New members start at the join point and never receive history. A `history_floor_msg_id` column enforces this server-side.
6. One shared group key per epoch, rotated by the owner, wrapped per member.
7. Group-removal events are client-encrypted `TEXT` messages, not a new server message type and not a server-generated `SYSTEM` event.
8. WebSocket push is best-effort and does not advance the cursor; HTTP fetch is the durable sync, and it advances the cursor only after the response is written.
9. The server returns `memberIds` to members because clients need them for key distribution and roster checks.
10. Deleted groups are hard-deleted; no tombstone.
11. No message retention job. Messages live until the group is deleted.
12. No new public HTTP routes. Every route requires a bearer JWT.
13. The server enforces owner-only group operations for this feature, replacing the older "clients enforce" rule.
14. Message submission is authenticated; sender identity is transient and never stored. Sealed sender remains out of scope.
15. Kick revokes the group's active invite. Leave does not.
16. Already-member join is idempotent even after code expiry or rotation.
17. Multiple WebSocket tabs are allowed; push skips only the originating socket, and multi-tab clients pass their own `since` for catch-up.
18. WebSocket sockets are scheduled to close at session expiry and re-authenticate before accepting a `MESSAGE`.

---

## 18. Open Questions

None blocking. The plan can proceed to implementation after approval.
