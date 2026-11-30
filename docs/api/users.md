# Users

## `GET /api/users/search?username=<name>`

Find one user by **exact** username. Bearer token needed.

Use it to get a `userId` before you create a direct conversation or add a group
member.

```powershell
curl.exe -H "Authorization: Bearer <token>" "http://localhost:8081/api/users/search?username=alice"
```

Rules:

- The name is trimmed. It is matched exactly and is case-sensitive.
- There is no partial match and no list. You get one user or `404`.
- `username` is required and at most 100 characters (`400` otherwise).
- You can find yourself.
- Deleted users are never found.

Answer `200`:

```json
{"success": true, "message": null, "data": {"userId": 7, "username": "alice"}}
```

Only `userId` and `username` are returned.

Errors: `400` "username is required", `404` "User not found".

Other methods return `405` with `Allow: GET`.
