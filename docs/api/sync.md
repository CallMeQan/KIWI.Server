# Sync

One stream of messages from **all** of the user's conversations. Use it after
login, after a reconnect, or when the app starts. Bearer token needed.

## `GET /api/sync`

| Query | Meaning |
|---|---|
| `since` | Return messages with an id above this. Default `0`. Must not be negative. |
| `limit` | Page size, `1` to `1000`. Default `100`. |

```powershell
curl.exe -H "Authorization: Bearer <token>" "http://localhost:8081/api/sync?since=0&limit=100"
```

Answer `200`: the same page shape as [message history](messages.md)
(`messages`, `nextCursor`, `hasMore`). Messages are in order of `messageId`,
oldest first, and each message has its `conversationId`.

```json
{
  "success": true,
  "message": null,
  "data": {"messages": [], "nextCursor": 345, "hasMore": false}
}
```

## What you get

A message is returned only if **all** of these are true:

1. You are a member of its conversation **now**.
2. Its id is above your `since`.
3. Its id is above your history floor for that conversation (you joined before
   it was sent).
4. It is a normal message, or a `SENDER_KEY` addressed to you.

So, after you are kicked or you leave, you no longer get anything from that
conversation, not even older messages.

## Client-owned cursor

The server does not remember where you stopped. Do this:

1. Start with `since = 0` (or the last `nextCursor` you saved on the device).
2. Call `/api/sync?since=<cursor>`.
3. Handle the messages. Save `nextCursor` as your new cursor.
4. If `hasMore` is `true`, go to step 2. Otherwise you are up to date.

`nextCursor` is the id of the last message in the page, or your own `since`
when the page is empty. Because ids only go up, saving the cursor and calling
again never skips a message.

## Sync and WebSocket together

1. Sync until `hasMore` is `false`.
2. Connect the WebSocket ([guide](../websocket.md)).
3. While connected, keep the highest `messageId` you got from pushes as the
   cursor.
4. After any disconnect, sync again from that cursor.

If a push arrives that you already got through sync, use `messageId` to ignore
the copy.

Errors: `400` "since must be a non-negative integer", `400` "limit must be
between 1 and 1000". Other methods return `405` with `Allow: GET`.

Sync returns messages only. Use `GET /api/conversations` to learn about new
conversations, member changes, and epochs.
