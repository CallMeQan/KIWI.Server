# HTTP API Conventions

Base path: `/api`. All responses are JSON unless noted.

## Response envelope

Every JSON API response uses the same envelope:

```json
{"success": true, "message": null, "data": {}}
```

Errors set `success` to `false`, put the reason in `message`, and set `data` to
`null`:

```json
{"success": false, "message": "Conversation not found", "data": null}
```

There is no error-code field in the response. Internal error codes exist only in
logs and tests.

## Authentication

Protected routes require:

```http
Authorization: Bearer <jwt>
```

Public routes:

- `GET /api/health`
- `POST /api/auth/register`
- `POST /api/auth/login`
- `POST /api/files` (uses a delivery token instead)

`OPTIONS` requests bypass the authentication filter, but the server does not add
CORS headers.

`POST /api/files` requires:

```http
Authorization: Delivery <token>
```

A missing or invalid bearer token returns `401` with
`WWW-Authenticate: Bearer`. An invalid delivery token returns `401` without that
header.

## Content types

JSON endpoints require a JSON request body and return
`application/json;charset=utf-8`. File upload accepts raw bytes; file download
returns `application/octet-stream`.

The JSON body limit is 1 MiB. A larger body returns `413`.

## IDs and time

- User, conversation, message, and file IDs are positive integers.
- Invalid or non-positive IDs return `400`.
- Timestamps are ISO-8601 instants in UTC, for example
  `2026-11-02T03:52:13.116Z`.

## Status codes

| Status | Meaning |
|---|---|
| `200` | Success |
| `201` | Created (register, group, invite, message, upload, token) |
| `400` | Malformed JSON, validation failure, wrong request shape |
| `401` | Missing, invalid, expired, or revoked credentials |
| `403` | Authenticated but not allowed |
| `404` | Missing resource or unknown path |
| `405` | Wrong method; `Allow` header names the required method |
| `409` | Conflict (duplicate username, duplicate member, future epoch) |
| `413` | JSON body or file too large |
| `426` | Plain HTTP request to the WebSocket endpoint |
| `500` | Unexpected server error; details stay in server logs |

Unknown paths return the standard `404` envelope instead of an HTML error page.
Unknown `/api/*` paths still pass through the authentication filter first, so an
unauthenticated request to an unknown API path returns `401`, not `404`.

## Pagination

Message reads and sync use the same page shape:

```json
{
  "messages": [],
  "nextCursor": 0,
  "hasMore": false
}
```

- `since` is exclusive and must be non-negative.
- `limit` defaults to `100` and must be between `1` and `1000`.
- `nextCursor` is the last returned `messageId`, or the input cursor when the
  page is empty.
- `sequence` equals `messageId` and is the cursor domain.
- The server never advances a cursor.

## Related docs

- [Auth](auth.md)
- [Users](users.md)
- [Keys](keys.md)
- [Conversations](conversations.md)
- [Messages](messages.md)
- [Sync](sync.md)
- [Files](files.md)
- [Health](health.md)
- [WebSocket](../websocket.md)
