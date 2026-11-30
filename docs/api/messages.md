# Messages

Send messages and read the history of one conversation. Bearer token needed.
The server stores `ciphertext` and `iv` as given and never opens them.
See [Messaging and sync](../features/messaging.md) for the big picture.

## Message types

| `messageType` | Use | `recipientId` | Who can read it |
|---|---|---|---|
| `TEXT` | A chat message | not allowed | All members who can see that point in history |
| `FILE_KEY` | The key and info for an uploaded file (encrypted by the client) | not allowed | Same as `TEXT` |
| `SENDER_KEY` | A key package for **one** member of a group | required | Only the recipient |

Any other value gives `400` "Invalid messageType". The value is case-sensitive.

## `POST /api/messages`

Save a message and push it to the other members.

Request:

```json
{
  "conversationId": 12,
  "ciphertext": "<opaque text>",
  "iv": "<opaque text>",
  "messageType": "TEXT",
  "clientMsgId": "c-0001",
  "epoch": 3,
  "recipientId": null
}
```

| Field | Rules |
|---|---|
| `conversationId` | Positive. The caller must be a member. |
| `ciphertext` | Required, not blank, at most 1,000,000 characters. |
| `iv` | Required, not blank, at most 64 characters. |
| `messageType` | `TEXT`, `FILE_KEY`, or `SENDER_KEY`. |
| `clientMsgId` | Required, 1 to 64 characters. You choose it. It makes sending safe to repeat. |
| `epoch` | **Required in groups.** Must be between `0` and the group's current epoch. Ignored in direct chats. |
| `recipientId` | Required for `SENDER_KEY`, must be `null` for the other types. |

Rules for `SENDER_KEY`:

- Only in groups (`400` "Sender key packages belong to group conversations").
- The recipient must be set (`400`), must not be the sender (`400`), and must be
  a member (`403` "Recipient is not a conversation member").

Answer `201`:

```json
{
  "success": true,
  "message": null,
  "data": {
    "messageId": 345,
    "clientMsgId": "c-0001",
    "createdAt": "2026-11-02T03:52:13.116Z",
    "duplicate": false
  }
}
```

The sender is always the signed-in user. A `senderId` in the request is ignored.

### Safe repeat (`duplicate`)

If you send the same `clientMsgId` again in the same conversation (and with the
same `recipientId`, for sender keys), the server does **not** save a second
message. It returns the first one with `duplicate: true` (still status `201`) and
pushes nothing. If a request times out, send it again with the same
`clientMsgId`.

Use a new `clientMsgId` for each new message. Random UUIDs work well.

### Errors

| Status | Message | Cause |
|---|---|---|
| `400` | ciphertext / iv / clientMsgId ... | A field rule failed |
| `400` | Invalid messageType | Unknown type |
| `400` | recipientId is only allowed for SENDER_KEY messages | |
| `403` | Not a conversation member | |
| `404` | Conversation not found | |
| `409` | Message epoch is ahead of the conversation | Group message with a missing, negative, or too high `epoch` |

### Realtime

After saving, the server pushes a `MESSAGE` over WebSocket to the members who
can see it. See [WebSocket](../websocket.md).

## `GET /api/messages/{conversationId}`

Read the history of one conversation, oldest first, in pages.

| Query | Meaning |
|---|---|
| `since` | Return messages with an id above this. Default `0`. |
| `limit` | Page size, `1` to `1000`. Default `100`. |

Answer `200`:

```json
{
  "success": true,
  "message": null,
  "data": {
    "messages": [
      {
        "messageId": 345,
        "sequence": 345,
        "conversationId": 12,
        "senderId": 7,
        "type": "TEXT",
        "recipientId": null,
        "epoch": 3,
        "ciphertext": "<opaque text>",
        "iv": "<opaque text>",
        "clientMsgId": "c-0001",
        "createdAt": "2026-11-02T03:52:13.116Z"
      }
    ],
    "nextCursor": 345,
    "hasMore": false
  }
}
```

Notes:

- In history the type field is named `type`. (In the send request and in
  WebSocket pushes it is `messageType`.)
- `SENDER_KEY` messages show up only for their recipient. The sender cannot read
  back the key packages they sent.
- **History floor:** you never see messages with an id at or below the point
  where you joined the group. A `since` below that point is raised to it.
- Page through the history: send `nextCursor` as the next `since` while
  `hasMore` is `true`.

Errors: `400` "since must be a non-negative integer", `400` "limit must be
between 1 and 1000", `400` "Invalid conversation ID", `403` "Not a conversation
member", `404` "Conversation not found".

To read all conversations at once, use [Sync](sync.md).
