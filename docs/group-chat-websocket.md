# Group Chat, Group Management, and WebSocket

**Status:** Implemented.  
**Contract:** `src/main/resources/schema.sql` is the source of truth.  
**Plan:** `docs/group-chat-websocket-plan.md`.

The server is a blind relay. It never parses or decrypts `ciphertext`, `iv`,
`encrypted_meta`, or group-key payloads. Group names, rosters, keys, and sender
identity live inside client ciphertext.

---

## 1. Endpoints

Every HTTP response uses the standard envelope:

```json
{"success": true, "message": null, "data": {}}
```

All routes require `Authorization: Bearer <jwt>`.

| Method | Path | Success | Purpose |
|---|---|---:|---|
| `POST` | `/api/conversations/direct` | `200` | Create or return a 1:1 conversation |
| `POST` | `/api/conversations/group` | `201` | Create a group; caller becomes `OWNER` |
| `GET` | `/api/conversations` | `200` | List the caller's conversations |
| `GET` | `/api/conversations/{id}` | `200` | Get one conversation |
| `PUT` | `/api/conversations/{id}/meta` | `200` | Owner replaces encrypted metadata |
| `POST` | `/api/conversations/{id}/invites` | `201` | Owner mints the active invite code |
| `DELETE` | `/api/conversations/{id}/invites` | `200` | Owner revokes the active invite |
| `POST` | `/api/conversations/join` | `200` | Redeem an invite code |
| `POST` | `/api/conversations/{id}/leave` | `200` | Member leaves |
| `DELETE` | `/api/conversations/{id}/members/{userId}` | `200` | Owner kicks a member |
| `DELETE` | `/api/conversations/{id}` | `200` | Owner hard-deletes the group |
| `POST` | `/api/messages` | `201` | Persist and relay a message |
| `GET` | `/api/messages/{conversationId}?since=&limit=` | `200` | Fetch messages |

`GET /ws?token=<jwt>` is the WebSocket endpoint. It is outside `/api/*`.

---

## 2. Conversations

### 2.1 Direct

```http
POST /api/conversations/direct
Authorization: Bearer <jwt>
Content-Type: application/json

{"peerId": 4}
```

The call is idempotent. The server locks both user rows in ascending ID order,
so concurrent calls from either peer return one conversation.

### 2.2 Group

```http
POST /api/conversations/group
Authorization: Bearer <jwt>
Content-Type: application/json

{"encryptedMeta": "<opaque client-encrypted group metadata>"}
```

The caller is inserted as `OWNER` in the same transaction. `encryptedMeta` is
stored and returned verbatim.

### 2.3 Conversation response

```json
{
  "conversationId": 12,
  "type": "GROUP",
  "encryptedMeta": "<opaque>",
  "createdAt": "2026-10-28T12:00:00Z",
  "memberIds": [1, 4, 9],
  "myRole": "OWNER",
  "lastMsgId": 87
}
```

`DIRECT` conversations have `encryptedMeta: null` and `myRole: "MEMBER"`.

### 2.4 Metadata

```http
PUT /api/conversations/{id}/meta
Authorization: Bearer <jwt>
Content-Type: application/json

{"encryptedMeta": "<opaque>"}
```

Owner only. Direct conversations return `400`; members return `403`.

---

## 3. Invite Codes

### 3.1 Mint

```http
POST /api/conversations/{id}/invites
Authorization: Bearer <jwt>
```

```json
{
  "inviteId": 33,
  "code": "K7QM3XZP9TRA",
  "expiresAt": "2026-10-29T12:00:00Z"
}
```

- Owner only.
- 12 Crockford Base32 characters.
- SHA-256 hash stored; raw code returned once.
- Multi-use until expiry or revocation.
- One active code per group; minting revokes the previous one.
- Default TTL: `KIWI_INVITE_TTL_MIN` (1440 minutes).
- Response includes `Cache-Control: no-store`.

### 3.2 Join

```http
POST /api/conversations/join
Authorization: Bearer <jwt>
Content-Type: application/json

{"code": "K7QM3XZP9TRA"}
```

The code is normalized by uppercasing and stripping hyphens/whitespace.
Invalid, expired, or revoked codes return `404`. An existing member retrying
the same code gets the conversation back with `200`.

New members start at the current `last_msg_id`. Both the delivery cursor and
`history_floor_msg_id` are initialized there, so `?since=0` cannot fetch
pre-join ciphertext.

### 3.3 Revoke

```http
DELETE /api/conversations/{id}/invites
Authorization: Bearer <jwt>
```

Owner only. Idempotent.

---

## 4. Membership Lifecycle

### Leave

```http
POST /api/conversations/{id}/leave
Authorization: Bearer <jwt>
```

Members only. The owner must delete the group instead. Response:

```json
{"conversationId": 12, "left": true}
```

### Kick

```http
DELETE /api/conversations/{id}/members/{userId}
Authorization: Bearer <jwt>
```

Owner only. The target must be a current member and cannot be the owner. The
kick transaction removes membership and revokes the active invite, so the
kicked member cannot rejoin with the old code.

```json
{"conversationId": 12, "memberIds": [1], "inviteRevoked": true}
```

### Delete

```http
DELETE /api/conversations/{id}
Authorization: Bearer <jwt>
```

Owner only. Hard-deletes the conversation row. Foreign keys cascade to
memberships, messages, and invite codes.

```json
{"conversationId": 12, "deleted": true}
```

---

## 5. Messages

### 5.1 Send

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

Allowed types: `TEXT`, `FILE_KEY`, `SENDER_KEY_DIST`.

```json
{
  "messageId": 91,
  "clientMsgId": "c0ffee00-0000-4000-8000-000000000001",
  "createdAt": "2026-10-28T12:00:00Z",
  "duplicate": false
}
```

- Duplicate `clientMsgId` returns the original message with `duplicate: true`.
- No sender ID is stored or returned.
- Server does not trim, decode, or transform `ciphertext` or `iv`.

### 5.2 Fetch

```http
GET /api/messages/12?since=87&limit=100
Authorization: Bearer <jwt>
```

```json
{
  "messages": [
    {
      "messageId": 88,
      "conversationId": 12,
      "ciphertext": "<opaque>",
      "iv": "<opaque>",
      "messageType": "TEXT",
      "clientMsgId": "...",
      "createdAt": "2026-10-28T12:00:01Z"
    }
  ],
  "nextCursor": 88,
  "hasMore": false
}
```

- Without `since`, use the caller's delivery cursor.
- With `since`, use the supplied value, clamped to `history_floor_msg_id`.
- `limit` default `100`, maximum `500`.
- The server advances the cursor only after the response is written.
- A dropped response does not skip messages. A failed cursor update may cause
  one duplicate page; clients deduplicate by `messageId`.
- Messages are never expired. Group deletion removes them.

---

## 6. WebSocket

### 6.1 Connect

```text
ws://<host>:<port>/ws?token=<jwt>
```

- Invalid or missing tokens close with `1008`.
- The raw token is never logged.
- The socket is scheduled to close at JWT/session expiry.
- A new login or logout closes the old socket with `1008`.
- Plain HTTP `GET /ws` returns `426 Upgrade Required`.

### 6.2 Envelope

```json
{
  "type": "MESSAGE",
  "conversationId": 12,
  "ciphertext": "<opaque>",
  "iv": "<opaque>",
  "messageType": "TEXT",
  "clientMsgId": "..."
}
```

Client to server: `PING`, `MESSAGE`.

Server to client:

- `PONG`
- `MESSAGE` with `messageId` and `createdAt`
- `ACK` with `messageId`, `clientMsgId`, `createdAt`, `duplicate`
- `ERROR` with `error` and optional `clientMsgId`
- `CONVERSATION_CHANGED` with `conversationId`, `memberIds`, `reason`
- `CONVERSATION_REMOVED` with `conversationId`, `reason`
- `CONVERSATION_DELETED` with `conversationId`

There is no `senderId`. Sender identity is inside the encrypted payload.

### 6.3 Delivery

- Every message is persisted before push.
- Push excludes only the socket that submitted the message.
- HTTP submissions push to all member sockets, including the sender's; clients
  deduplicate by `messageId` or `clientMsgId`.
- Push is best-effort. If a socket is offline or the send fails, HTTP fetch
  remains the durable recovery path.
- Push does not advance the delivery cursor.

---

## 7. Client Key Contract

The server does not implement any of this.

- Direct chats use X3DH with the peer's signed pre-key.
- Groups use a shared group key per epoch, generated and rotated by the owner.
- Group metadata is encrypted with the current epoch key.
- `SENDER_KEY_DIST` carries per-member wrapped group keys; the server relays it
  as opaque ciphertext.
- On removal, the owner sends an encrypted `GROUP_EVENT`, increments the epoch,
  updates metadata, and distributes the new key only to remaining members.
- A removed member keeps old ciphertext already on their device. The new epoch
  prevents reading new messages.

---

## 8. Security Invariants

1. No server-side content crypto. Only JWT HMAC and token/invite hashing are
   allowed.
2. `ciphertext`, `iv`, and `encrypted_meta` are stored and returned verbatim.
3. `messages` has no sender attribution. Submission is authenticated, but the
   link is not stored or returned.
4. Every send, fetch, and WebSocket message checks membership.
5. Owner-only operations are enforced by the server.
6. Invite codes are stored only as SHA-256 hashes. Raw codes are never logged.
7. Kick revokes the active invite.
8. New members cannot fetch pre-join history.
9. Group deletion hard-deletes all related rows.
10. Logs never contain JWTs, invite codes, ciphertext, IVs, metadata, or keys.

`SecurityInvariantTest` scans `service`, `http`, `dao`, `delivery`, `invite`,
and `ws` for forbidden crypto imports.

---

## 9. Operational Cleanup

Expired delivery tokens:

```sql
DELETE FROM delivery_tokens
WHERE expires_at < now() - interval '7 days';
```

Expired or revoked invite codes:

```sql
DELETE FROM group_invite_codes
WHERE expires_at < now() - interval '7 days'
   OR (revoked_at IS NOT NULL AND revoked_at < now() - interval '7 days');
```

Orphan file cleanup remains manual; see
`docs/key-bundle-and-file-attachments.md`.

---

## 10. Manual Smoke

Register and log in Alice and Bob first.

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

# Alice fetches, then kicks Bob
curl.exe -i "http://localhost:8080/api/messages/1?limit=100" `
  -H "Authorization: Bearer <alice-jwt>"

curl.exe -i -X DELETE http://localhost:8080/api/conversations/1/members/2 `
  -H "Authorization: Bearer <alice-jwt>"

# Bob is rejected after the kick
curl.exe -i "http://localhost:8080/api/messages/1" `
  -H "Authorization: Bearer <bob-jwt>"

# Alice deletes the group
curl.exe -i -X DELETE http://localhost:8080/api/conversations/1 `
  -H "Authorization: Bearer <alice-jwt>"
```

For WebSocket, connect to `ws://localhost:8080/ws?token=<jwt>` with a client
that can set the query token. Confirm `PING`/`PONG`, sender `ACK`, peer
`MESSAGE`, and `1008` on invalid tokens or revoked sessions.

---

## 11. Testing

```powershell
$env:KIWI_TEST_DB_URL="jdbc:postgresql://localhost:5432/mydb"
$env:KIWI_TEST_DB_USER="postgres"
$env:KIWI_TEST_DB_PASSWORD="<password>"
.\gradlew.bat clean test
```

The final acceptance run must use real PostgreSQL. Tests clean up their own
rows.

Current suite: 127 tests, 0 failures, 0 skipped.

Coverage includes:

- Direct create idempotency and concurrency
- Group owner roles and exact metadata
- Invite mint/revoke/expiry/multi-use/concurrency
- Leave, kick, delete, and invite revocation
- Message dedup, 100-message offline delivery, per-member cursors, history floor
- Opaque WebSocket relay, ACK, PING/PONG, invalid token, session revocation,
  kicked member rejection, and session expiry

---

## 12. Known Gaps

- No rate limiting for invite redemption, message send, or WebSocket connects.
- No automatic invite cleanup.
- No ownership transfer; owner must delete instead of leaving.
- No direct-conversation deletion or leave.
- No message edit, delete, reactions, read receipts, typing, or presence.
- No multi-device support; one active session per user.
- No server-side key verification or group key generation.
- The owner may rotate a group key late if they are offline when a member
  leaves.
- A removed member can keep old ciphertext already on their device.
- No WebSocket replay after reconnect; HTTP fetch is the recovery path.
- No WebSocket compression, binary frames, or protocol-level ping.
- No CORS headers.
