# WebSocket Protocol

Endpoint:

```text
ws://<host>:<port>/ws?token=<jwt>
```

Use `wss://` behind a TLS-terminating reverse proxy. The JWT is the same token
returned by register or login.

## Connection lifecycle

- A plain HTTP request to `/ws` returns `426 Upgrade Required`.
- The upgrade authenticates the `token` query parameter.
- An invalid or revoked token completes the upgrade and then closes with
  `1008` and reason `Authentication required`.
- The socket closes with `1008` when its session is revoked, when the token
  expires, or when the server stops.
- Idle timeout is 60 seconds.
- Maximum text message size is 1 MiB.
- Authentication is rechecked on every client `MESSAGE`. A failure closes the
  socket.

## Envelopes

The server omits null fields. `type` identifies the envelope.

### Client to server

| `type` | Purpose |
|---|---|
| `PING` | Liveness; server replies `PONG` |
| `MESSAGE` | Send a message through the same service as `POST /api/messages` |

`MESSAGE` fields:

```json
{
  "type": "MESSAGE",
  "conversationId": 12,
  "ciphertext": "<opaque>",
  "iv": "<opaque>",
  "messageType": "TEXT",
  "clientMsgId": "<client id>",
  "epoch": 3,
  "recipientId": null
}
```

`epoch` and `recipientId` follow the same rules as the HTTP send endpoint.

### Server to client

| `type` | Purpose |
|---|---|
| `PONG` | Reply to `PING` |
| `ACK` | Message accepted; sent to the submitting socket |
| `ERROR` | Envelope or send failure |
| `MESSAGE` | Persisted message push |
| `CONVERSATION_CHANGED` | Membership or metadata change |
| `CONVERSATION_REMOVED` | Caller was removed or left |
| `CONVERSATION_DELETED` | Group hard-deleted |

#### `ACK`

```json
{
  "type": "ACK",
  "conversationId": 12,
  "messageId": 88,
  "sequence": 88,
  "clientMsgId": "<client id>",
  "createdAt": "2026-11-02T03:52:13Z",
  "duplicate": false
}
```

A duplicate send returns the original `messageId` with `duplicate: true` and is
not pushed again.

#### `MESSAGE`

```json
{
  "type": "MESSAGE",
  "conversationId": 12,
  "messageId": 88,
  "sequence": 88,
  "senderId": 1,
  "recipientId": 4,
  "epoch": 3,
  "clientMsgId": "<client id>",
  "ciphertext": "<opaque>",
  "iv": "<opaque>",
  "messageType": "SENDER_KEY",
  "createdAt": "2026-11-02T03:52:13Z"
}
```

- `recipientId` is absent for `TEXT` and `FILE_KEY`.
- `epoch` is absent for direct messages.
- `senderId` is server-derived.
- `sequence` equals `messageId`.

Routing:

- `TEXT` and `FILE_KEY` go to conversation members whose history floor is below
  the message ID.
- `SENDER_KEY` goes only to `recipientId`.
- The submitting connection is skipped. Other sessions of the same user may
  still receive the push.
- Push is best-effort and happens after the database commit. Use HTTP history or
  sync after reconnect.

#### `ERROR`

```json
{"type": "ERROR", "error": "conversationId is required", "clientMsgId": "<client id>"}
```

Possible errors:

- `Malformed envelope`
- `Missing envelope type`
- `Unsupported envelope type`
- `conversationId is required`
- Any expected send error message (`409` epoch, `403` membership, `400`
  validation)
- `Internal server error`

#### `CONVERSATION_CHANGED`

```json
{
  "type": "CONVERSATION_CHANGED",
  "conversationId": 12,
  "memberIds": [1, 4, 9],
  "reason": "MEMBER_ADDED",
  "epoch": 4,
  "affectedUserId": 9
}
```

Reasons:

- `CREATED` for a new direct or group conversation.
- `META` after metadata replacement; `affectedUserId` absent.
- `MEMBER_ADDED`; `affectedUserId` is the added user.
- `MEMBER_JOINED`; `affectedUserId` is the user who redeemed an invite code.
- `MEMBER_LEFT`; `affectedUserId` is the leaving user.
- `MEMBER_KICKED`; `affectedUserId` is the removed user.

`memberIds` is the roster after the change.

#### `CONVERSATION_REMOVED`

```json
{
  "type": "CONVERSATION_REMOVED",
  "conversationId": 12,
  "userId": 9,
  "reason": "KICKED",
  "epoch": 4
}
```

Reasons: `LEFT` or `KICKED`. Sent only to the affected user.

#### `CONVERSATION_DELETED`

```json
{"type": "CONVERSATION_DELETED", "conversationId": 12}
```

Sent to members when a group is deleted. For a final owner leave it is sent to
the leaving owner.

## Example exchange

```text
client: {"type":"PING"}
server: {"type":"PONG"}

client: {"type":"MESSAGE","conversationId":12,"ciphertext":"...","iv":"...","messageType":"TEXT","clientMsgId":"m1","epoch":3}
server: {"type":"ACK","conversationId":12,"messageId":88,"sequence":88,"clientMsgId":"m1","createdAt":"...","duplicate":false}
server: {"type":"MESSAGE","conversationId":12,"messageId":88,"sequence":88,"senderId":1,"epoch":3,"clientMsgId":"m1","ciphertext":"...","iv":"...","messageType":"TEXT","createdAt":"..."}
```

## Limits and failure behavior

- One socket tracks one session. Re-login revokes the old session and closes its
  sockets.
- No message content is logged.
- No delivery receipt exists. The client acknowledges nothing to the server.
- Realtime state is in memory and is not shared across server instances.

## Related

- [Messages API](api/messages.md) for send rules.
- [Conversations API](api/conversations.md) for event causes.
- [Security](security.md) for authentication details.
