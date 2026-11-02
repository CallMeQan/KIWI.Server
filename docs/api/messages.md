# Message API

Routes under `/api/messages`. All require a bearer token.

Message content is opaque. The server validates shape, size, membership,
message type, epoch, and recipient rules; it never reads `ciphertext` or `iv`.

## Send message

`POST /api/messages`

Request:

```json
{
  "conversationId": 12,
  "ciphertext": "<opaque ciphertext>",
  "iv": "<opaque iv>",
  "messageType": "TEXT",
  "clientMsgId": "0b9f3d9e-7c2a-4f4e-9b2a-1d6f7e8a9b0c",
  "epoch": 3,
  "recipientId": null
}
```

Response `201`:

```json
{
  "success": true,
  "message": null,
  "data": {
    "messageId": 88,
    "clientMsgId": "0b9f3d9e-7c2a-4f4e-9b2a-1d6f7e8a9b0c",
    "createdAt": "2026-11-02T03:52:13Z",
    "duplicate": false
  }
}
```

`messageId` is also the message `sequence` used by cursors. The HTTP send
response does not repeat `sequence`; use `messageId`.

### Message types

| Type | Meaning | Recipient |
|---|---|---|
| `TEXT` | Normal encrypted message | Must be absent |
| `FILE_KEY` | Encrypted file key / file reference | Must be absent |
| `SENDER_KEY` | Sender-key package for one member | Required; must be a group member other than the sender |

### Validation

- `conversationId` must be positive.
- `ciphertext` is required, non-blank, and at most 1,000,000 characters.
- `iv` is required, non-blank, and at most 64 characters.
- `clientMsgId` is required and 1-64 characters.
- `messageType` must be one of the three types above.
- The sender must be a member; otherwise `403`.
- A missing conversation returns `404`.

### Group epoch

- Group messages require a non-null `epoch`.
- `0 <= epoch <= conversations.epoch` is accepted.
- A missing, negative, or future epoch returns `409`.
- Direct messages ignore `epoch` and store `null`.

### Sender-key rules

- `SENDER_KEY` is allowed only in a group conversation.
- `recipientId` is required.
- `recipientId` must not equal the sender.
- The recipient must be a current member; otherwise `403`.
- `TEXT` or `FILE_KEY` with a non-null `recipientId` returns `400`.

### Idempotency and dedup

Duplicate identity is:

```text
(conversation_id, sender_id, COALESCE(recipient_id, 0), client_msg_id)
```

- Retrying the same package returns the original `messageId` with
  `duplicate: true`.
- A duplicate does not create a row, advance `last_msg_id`, or repush over
  WebSocket.
- The same `clientMsgId` addressed to a different recipient is a distinct
  message.

### Transaction behavior

The conversation row is locked before membership, epoch, and recipient checks.
The message insert and `conversations.last_msg_id` update commit together.
Realtime push happens after commit and is best-effort.

## Read conversation history

`GET /api/messages/{conversationId}?since=&limit=`

Requires membership.

Query parameters:

| Parameter | Default | Rules |
|---|---|---|
| `since` | `0` | Exclusive cursor, non-negative |
| `limit` | `100` | 1-1000 |

Response `200`: a message page.

```json
{
  "success": true,
  "message": null,
  "data": {
    "messages": [
      {
        "messageId": 88,
        "sequence": 88,
        "conversationId": 12,
        "senderId": 1,
        "type": "TEXT",
        "recipientId": null,
        "epoch": 3,
        "ciphertext": "<opaque>",
        "iv": "<opaque>",
        "clientMsgId": "0b9f3d9e-7c2a-4f4e-9b2a-1d6f7e8a9b0c",
        "createdAt": "2026-11-02T03:52:13Z"
      }
    ],
    "nextCursor": 88,
    "hasMore": false
  }
}
```

Behavior:

- Messages are ordered by `messageId` ascending.
- The effective cursor is `max(since, historyFloorMsgId)`.
- The history floor prevents a new group member from reading pre-join messages,
  even with `since=0`.
- `nextCursor` is the last returned message ID, or the effective cursor when the
  page is empty.
- `hasMore` reports whether another page exists.
- The read never advances server-side state.
- `SENDER_KEY` rows are returned only when `recipient_id` equals the viewer.
  A sender therefore does not see their own outbound sender-key packages in
  history; recipients receive them through WebSocket or sync.

Errors: `400` invalid ID, `since`, or `limit`; `403` non-member; `404` missing
conversation.

## HTTP versus WebSocket send

Both paths use the same service and rules. Differences:

| Aspect | HTTP | WebSocket |
|---|---|---|
| Success response | `201` with `SendMessageResponse` | `ACK` envelope with `sequence` |
| Error response | Standard JSON envelope with status | `ERROR` envelope |
| Push | Realtime push after commit | Realtime push after commit |

## Related

- [Sync](sync.md) for the global stream.
- [WebSocket](../websocket.md) for push and ACK envelopes.
