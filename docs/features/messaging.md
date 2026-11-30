# Messaging and Sync

How messages travel through the server, from send to read. For exact fields see
[Messages](../api/messages.md), [Sync](../api/sync.md), and
[WebSocket](../websocket.md).

## What the server knows about a message

| Stored | Source |
|---|---|
| `messageId` | Made by the database. It always goes up and is shared by all conversations. |
| `conversationId` | From the request, after a membership check |
| `senderId` | From the signed-in user. Never from the request. |
| `recipientId` | From the request, only for `SENDER_KEY` |
| `epoch` | From the request, groups only |
| `ciphertext`, `iv` | From the request. Stored without change. |
| `messageType` | `TEXT`, `FILE_KEY`, or `SENDER_KEY` |
| `clientMsgId` | From the request. Used to avoid duplicates. |
| `createdAt` | Made by the database |

The server does not parse or check `ciphertext`. It only limits its size.

## Send steps

Over HTTP (`POST /api/messages`) or WebSocket (`MESSAGE`), the server does this:

1. **Check the fields** (sizes, type, required values).
2. **Start a transaction** and lock the conversation row.
3. **Check membership.** Not a member means `403`.
4. **Check the epoch** (groups) and the **recipient** (`SENDER_KEY`).
5. **Insert** the message. If the same `clientMsgId` already exists, no row is
   added and the first message is returned with `duplicate: true`.
6. **Update** `last_msg_id` of the conversation.
7. **Commit.**
8. **Push** the message over WebSocket to the right members. A push failure is
   logged only. The message is already safe.

Because of the lock in step 2, messages in one conversation get ids in the same
order that they were saved.

## Message types

- **`TEXT`.** A normal chat message. Everyone who can see that part of the
  history can read it.
- **`FILE_KEY`.** Carries the key (and details) of an uploaded file, encrypted
  by the client. It is sent like `TEXT`. The server treats the two the same,
  except for the type label. See [Files](../api/files.md).
- **`SENDER_KEY`.** A key package for one member of a group. It has a
  `recipientId`. Only that user gets it (history, sync, and push). Even the
  sender cannot read it back.

## No duplicates (`clientMsgId`)

The client picks a `clientMsgId` (at most 64 characters, for example a UUID).
The server treats a message as the same one when the conversation, the sender,
the `recipientId` (or none), and the `clientMsgId` all match. A repeat
returns `duplicate: true` and nothing is pushed again.

This makes it safe to retry after a timeout or a lost answer.

## Who receives a push

- Normal messages go to all members whose history floor is below the message id.
  That includes the sender's other devices or tabs.
- `SENDER_KEY` messages go only to the recipient.
- A message sent over a WebSocket is not pushed back to that same socket. The
  sender gets an `ACK` there.
- A message sent over HTTP is pushed to all the sender's sockets, too.

## Reading messages

| Way | Use it for | Cursor |
|---|---|---|
| `GET /api/messages/{conversationId}` | Scrolling the history of one conversation | `since` is a message id |
| `GET /api/sync` | Getting everything new from all conversations | `since` is a message id |
| WebSocket `MESSAGE` push | Live updates | none |

All three use the same ids. `sequence` always equals `messageId`, and a higher
id is always a newer message. This is why one cursor works for sync across
every conversation.

The server never stores your cursor. The client keeps the highest `messageId`
it has handled and sends it as `since`. See [Sync](../api/sync.md) for the loop.

## Visibility rules (the same in history, sync, and push)

A user sees a message only if all of these are true:

1. They are a member of the conversation now.
2. The message id is above their history floor in that conversation.
3. The message is not a `SENDER_KEY`, or it is a `SENDER_KEY` addressed to them.

## Catching up after being offline

1. Call `GET /api/sync` with your saved cursor until `hasMore` is `false`.
2. Call `GET /api/conversations` to learn about new conversations, new members,
   and new epochs (events sent while you were offline are not replayed).
3. Open the WebSocket.

## Limits

| Item | Limit |
|---|---|
| `ciphertext` | 1,000,000 characters |
| `iv` | 64 characters |
| `clientMsgId` | 1 to 64 characters |
| Page size | 1 to 1000 (default 100) |
| WebSocket frame | 1 MiB |
| HTTP JSON body | 1 MiB |

The server has no delivery receipts, read receipts, edits, or deletes of single
messages.
