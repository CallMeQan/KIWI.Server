# Users API

Routes: `/api/users/*`. All require a bearer token.

## Search user by exact username

`GET /api/users/search?username=<exact username>`

Response `200`:

```json
{"userId": 7, "username": "bob"}
```

Rules:

- Exact, case-sensitive match. Trim surrounding whitespace from the query.
- Soft-deleted accounts are treated as not found.
- Only `userId` and `username` are returned. No display name, avatar, email, or
  profile data.
- No partial search, prefix search, or multi-result list.
- The caller may match their own username.
- Missing, blank, or longer-than-100-character queries return `400`.
- An unknown username returns `404 User not found`.
- A missing or invalid token returns `401`.

Any authenticated user can learn whether an exact username exists. That is the
feature; there is no unauthenticated search.

## Errors

| Status | Condition |
|---|---|
| `400` | Missing, blank, or oversized `username` query |
| `401` | Missing or invalid bearer token |
| `404` | No active user has that exact username |
| `405` | Wrong method |

## Related

- [Auth](auth.md) for registration and login.
- [Conversations](conversations.md) for opening a direct chat with the returned
  user ID.
