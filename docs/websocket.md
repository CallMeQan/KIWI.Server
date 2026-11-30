# WebSocket

The WebSocket gives clients realtime updates, and it is a second way to send
messages. Everything it shows is saved in the database first. HTTP history and
sync ([Messages](api/messages.md), [Sync](api/sync.md)) are always the way to
catch up after a lost connection.

## Connect

```text
ws://<host>:<port>/ws?token=<jwt>
```

- `token` is the same JWT you get from login or register.
- The token is checked when the connection opens. If it is missing, invalid,
  expired, or revoked, the server accepts the connection and then closes it
  at once with close code **1008** and reason `Authentication required`.
- A normal HTTP request (no upgrade) to `/ws` gets status `426`.
- A user may open several sockets at the same time (for example, one per tab).
  Each is tracked on its own.
- JSON text frames only. One frame may be at most 1 MiB.
- The server closes a socket that is idle for **60 seconds**. The server does
  not send pings. Send a `PING` envelope every 20 to 30 seconds to keep the
  connection alive.

## When the server closes the socket

All of these use close code **1008**:

| Reason text | Cause |
|---|---|
| `Authentication required` | Bad token at connect time |
| `Session ended` | You logged out, logged in somewhere else, the token expired, or a later `MESSAGE` found the session no longer valid |
| `Server stopping` | The server is shutting down |

After a close, log in again if needed, reconnect, and then catch up with
`GET /api/sync` and `GET /api/conversations`.

## Envelope format

Every frame is one JSON object called an envelope. The field `type` says what
it is. Fields that are empty (`null`) are left out of server frames.

Times are ISO-8601 UTC, like `2026-11-02T03:52:13.116Z`.

## Client to server

### `PING`

```json
{"type":"PING"}
```

Answer: `{"type":"PONG"}`.

### `MESSAGE`

Send a message. The fields are the same as `POST /api/messages`
([details and rules](api/messages.md)).

```json
{
  "type": "MESSAGE",
  "conversationId": 12,
  "ciphertext": "<opaque>",
  "iv": "<opaque>",
  "messageType": "TEXT",
  "clientMsgId": "c-0001",
  "epoch": 3,
  "recipientId": null
}
```

- `conversationId`, `ciphertext`, `iv`, `messageType`, `clientMsgId` are required.
- `epoch` is required for group conversations.
- `recipientId` is required for `SENDER_KEY` and not allowed for other types.
- The sender is always the user of the socket.
- Each `MESSAGE` re-checks that the session is still active. If it is not, the
  server closes the socket.

Answer: an `ACK` on success, or an `ERROR` on failure.

## Server to client

### `PONG`

```json
{"type":"PONG"}
```

### `ACK`

The message was saved.

```json
{
  "type": "ACK",
  "conversationId": 12,
  "messageId": 345,
  "sequence": 345,
  "clientMsgId": "c-0001",
  "createdAt": "2026-11-02T03:52:13.116Z",
  "duplicate": false
}
```

`duplicate: true` means the server already had a message with this
`clientMsgId`. It returns the first one and sends nothing new to other users.

### `ERROR`

```json
{"type":"ERROR","error":"Conversation not found","clientMsgId":"c-0001"}
```

`clientMsgId` is the one you sent, so you can match the error to the message.
It is left out when it is not known. Possible `error` texts:

| Text | Meaning |
|---|---|
| `Malformed envelope` | The frame was not valid JSON |
| `Missing envelope type` | No `type` field |
| `Unsupported envelope type` | `type` is not `PING` or `MESSAGE` |
| `conversationId is required` | `MESSAGE` without a conversation |
| Any validation or access message | Same text as the HTTP API gives, for example `Not a conversation member`, `Message epoch is ahead of the conversation`, `Invalid messageType` |
| `Internal server error` | Unexpected failure. Details are in the server log. |

The socket stays open after an `ERROR`.

### `MESSAGE` (push)

A new message in a conversation you are in.

```json
{
  "type": "MESSAGE",
  "conversationId": 12,
  "messageId": 345,
  "sequence": 345,
  "senderId": 7,
  "recipientId": null,
  "epoch": 3,
  "clientMsgId": "c-0001",
  "ciphertext": "<opaque>",
  "iv": "<opaque>",
  "messageType": "TEXT",
  "createdAt": "2026-11-02T03:52:13.116Z"
}
```

Who gets it:

- A normal message goes to every member whose history floor is below the
  message id (so a member who joined later does not get older messages), on
  every socket they have open.
- A `SENDER_KEY` message goes only to its `recipientId`.
- If you sent the message over a socket, **that socket** does not get its own
  `MESSAGE`. It gets the `ACK`. Your other sockets get the `MESSAGE`.
- If you sent the message over HTTP, all your sockets get the `MESSAGE`,
  including the one you may be using to listen.

Note: the push uses the field name `messageType`. The HTTP history uses `type`
for the same value.

### `CONVERSATION_CHANGED`

The conversation was created or its members or info changed. Sent to every
current member (see the table for exceptions).

```json
{
  "type": "CONVERSATION_CHANGED",
  "conversationId": 12,
  "memberIds": [7, 9, 15],
  "reason": "MEMBER_ADDED",
  "epoch": 4,
  "affectedUserId": 15
}
```

| `reason` | When | `affectedUserId` | Sent to |
|---|---|---|---|
| `CREATED` | A direct conversation was requested, or a group was created | none | all members |
| `META` | The owner changed the group info | none | all members |
| `MEMBER_ADDED` | The owner added a member | the new member | all members, including the new one |
| `MEMBER_JOINED` | Someone joined with an invite code | the new member | all members, including the new one |
| `MEMBER_LEFT` | A member left | the member who left | the remaining members |
| `MEMBER_KICKED` | The owner removed a member | the removed member | the remaining members |

`memberIds` is the list of members after the change. `epoch` is the new epoch.
`CREATED` for a direct conversation is sent every time `POST
/api/conversations/direct` is called, even when the conversation already existed.

When the epoch goes up (`MEMBER_ADDED`, `MEMBER_JOINED`, `MEMBER_LEFT`,
`MEMBER_KICKED`), clients should refresh the group's keys.

### `CONVERSATION_REMOVED`

Sent only to the user who lost access.

```json
{"type":"CONVERSATION_REMOVED","conversationId":12,"userId":15,"reason":"KICKED","epoch":5}
```

`reason` is `LEFT` or `KICKED`.

### `CONVERSATION_DELETED`

The group is gone. Sent to every former member (when the last owner leaves a
group alone, only to that user).

```json
{"type":"CONVERSATION_DELETED","conversationId":12}
```

## Typical flow

1. Log in over HTTP. Keep the `token`.
2. Call `GET /api/sync` (and `GET /api/conversations`) to load what you missed.
3. Open `ws://host:port/ws?token=...`.
4. Send `PING` on a timer. Send `MESSAGE` frames, wait for `ACK`.
5. On `MESSAGE` push, show or decrypt it. Save `messageId` as your latest
   cursor.
6. On close, reconnect with a valid token and go back to step 2. Messages are
   never lost: they are in the database, and sync starts from your saved cursor.

## Limits

- Pushes are best effort. If the socket write fails, the server logs it and
  drops the socket. The message is still saved, and sync will return it.
- Realtime delivery works only for sockets connected to this same server
  process.
