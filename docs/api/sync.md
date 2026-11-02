# Sync API

`GET /api/sync?since=&limit=`

Requires a bearer token. Returns one ordered stream across every conversation
the caller belongs to.

## Query parameters

| Parameter | Default | Rules |
|---|---|---|
| `since` | `0` | Exclusive message ID cursor; must be non-negative |
| `limit` | `100` | 1-1000 |

The cursor is client-owned. The server never advances or stores it.

## Response

Same page shape as message history:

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
        "clientMsgId": "<client id>",
        "createdAt": "2026-11-02T03:52:13Z"
      }
    ],
    "nextCursor": 88,
    "hasMore": false
  }
}
```

## Stream rules

- Includes messages from all direct and group conversations the caller belongs
  to.
- Ordered by global `message_id` ascending.
- Applies each conversation's `history_floor_msg_id`; pre-join group history is
  excluded.
- Returns `SENDER_KEY` rows only when `recipient_id` is the caller. A member
  never receives another member's key package.
- Excludes no other message type.
- `since` is exclusive: a message with `messageId == since` is not returned.
- `nextCursor` is the last returned message ID, or the input cursor on an empty
  page.
- `hasMore` is true when at least one more row exists above the page.
- Repeating the same request returns the same page; no server state changes.

## Paging example

First call `since=0&limit=2` returns messages `1` and `2`, `hasMore=true`,
`nextCursor=2`. The next call uses `since=2&limit=2` and returns messages above
`2`. When the page is empty, `nextCursor` stays at the input cursor.

## Errors

| Status | Condition |
|---|---|
| `400` | Negative `since` or `limit` outside 1-1000 |
| `401` | Missing or invalid bearer token |
| `405` | Non-GET method |

## Why a global stream

A client can recover offline state with one cursor instead of one cursor per
conversation. Per-conversation history remains available through
[`GET /api/messages/{conversationId}`](messages.md).
