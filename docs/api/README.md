# HTTP API

Base path: `/api`. All endpoints are served by the same port as the WebSocket.

## All endpoints

| Method | Path | Auth | Page |
|---|---|---|---|
| GET | `/api/health` | none | [Health](health.md) |
| POST | `/api/auth/register` | none | [Auth](auth.md) |
| POST | `/api/auth/login` | none | [Auth](auth.md) |
| POST | `/api/auth/logout` | Bearer | [Auth](auth.md) |
| GET | `/api/auth/me` | Bearer | [Auth](auth.md) |
| GET | `/api/users/search?username=` | Bearer | [Users](users.md) |
| PUT | `/api/keys/bundle` | Bearer | [Keys](keys.md) |
| GET | `/api/keys/bundle/{userId}` | Bearer | [Keys](keys.md) |
| POST | `/api/conversations/direct` | Bearer | [Conversations](conversations.md) |
| POST | `/api/conversations/group` | Bearer | [Conversations](conversations.md) |
| GET | `/api/conversations` | Bearer | [Conversations](conversations.md) |
| GET | `/api/conversations/{id}` | Bearer | [Conversations](conversations.md) |
| PUT | `/api/conversations/{id}/meta` | Bearer, owner | [Conversations](conversations.md) |
| POST | `/api/conversations/{id}/members` | Bearer, owner | [Conversations](conversations.md) |
| DELETE | `/api/conversations/{id}/members/{userId}` | Bearer, owner | [Conversations](conversations.md) |
| POST | `/api/conversations/{id}/invites` | Bearer, owner | [Conversations](conversations.md) |
| DELETE | `/api/conversations/{id}/invites` | Bearer, owner | [Conversations](conversations.md) |
| POST | `/api/conversations/join` | Bearer | [Conversations](conversations.md) |
| POST | `/api/conversations/{id}/leave` | Bearer | [Conversations](conversations.md) |
| DELETE | `/api/conversations/{id}` | Bearer, owner | [Conversations](conversations.md) |
| POST | `/api/messages` | Bearer | [Messages](messages.md) |
| GET | `/api/messages/{conversationId}` | Bearer | [Messages](messages.md) |
| GET | `/api/sync` | Bearer | [Sync](sync.md) |
| POST | `/api/files/token` | Bearer | [Files](files.md) |
| POST | `/api/files` | Delivery token | [Files](files.md) |
| GET | `/api/files/{fileId}` | Bearer | [Files](files.md) |

Realtime: see [WebSocket](../websocket.md).

## Response envelope

Every JSON answer has the same three fields:

```json
{"success": true, "message": null, "data": {}}
```

On an error, `success` is `false`, `message` says why, and `data` is `null`:

```json
{"success": false, "message": "Conversation not found", "data": null}
```

There is no error-code field. Use the HTTP status, and treat `message` as text
for people. Many success answers have `data: null` too (for example logout).

All JSON answers use `Content-Type: application/json;charset=utf-8`. File
download is the exception (see [Files](files.md)).

## Authentication

Send the login token on every protected route:

```http
Authorization: Bearer <token>
```

The scheme word is not case-sensitive. The token comes from register or login.

Public routes (no header needed): `GET /api/health`, `POST /api/auth/register`,
`POST /api/auth/login`, and `POST /api/files` (which needs a delivery token
instead):

```http
Authorization: Delivery <token>
```

A missing, bad, expired, or revoked bearer token gives `401` with the header
`WWW-Authenticate: Bearer`. A bad delivery token gives `401` without that
header.

`OPTIONS` requests skip the login check, but the server sends no CORS headers.

## Request rules

- Send JSON bodies for all JSON endpoints. The body can be at most 1 MiB
  (`413` if larger). A missing body gives `400` "Request body is required"
  (except for the invite request, where the body is optional). Bad JSON gives
  `400` "Malformed JSON body".
- Unknown JSON fields are ignored. A missing field is treated as empty (`null`,
  or `0` for numbers) and then fails validation with `400`.
- Ids are positive whole numbers. A bad id in the path gives `400`
  ("Invalid conversation ID", "Invalid user ID", or "Invalid file ID").
- Times are ISO-8601 UTC, for example `2026-11-02T03:52:13.116Z`.

## Status codes

| Status | Meaning |
|---|---|
| `200` | OK |
| `201` | Created: register, group, invite, message, upload token, file |
| `400` | Bad JSON, failed validation, or bad id |
| `401` | Not signed in, or bad credentials |
| `403` | Signed in, but not allowed (not a member, not the owner) |
| `404` | Not found, or unknown path |
| `405` | Wrong HTTP method. The `Allow` header says which one is accepted. |
| `409` | Conflict: username taken, already a member, epoch ahead |
| `413` | JSON body or file too big |
| `426` | Plain HTTP request to `/ws` |
| `500` | Unexpected error. Details are only in the server log. |

An unknown path under `/api/` still goes through the login check first, so
without a token it returns `401`, not `404`. Paths outside `/api/` return `404`.

## Pagination

History and sync return the same page shape:

```json
{"messages": [], "nextCursor": 0, "hasMore": false}
```

| Query parameter | Meaning |
|---|---|
| `since` | Return messages with an id **greater than** this. Optional, default `0`, must not be negative. |
| `limit` | Page size. Optional, default `100`, from `1` to `1000`. |

- `nextCursor` is the id of the last message in the page. For an empty page it
  is the cursor you sent (or the history floor, for conversation history).
- `hasMore` is `true` when another page is waiting.
- `sequence` always equals `messageId`.
- The server never saves your cursor. Keep it in the client and send it back as
  `since`.

## Pages

- [Health](health.md)
- [Auth](auth.md)
- [Users](users.md)
- [Keys](keys.md)
- [Conversations](conversations.md)
- [Messages](messages.md)
- [Sync](sync.md)
- [Files](files.md)
