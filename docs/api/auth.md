# Authentication API

Routes: `/api/auth/*`.

## Register

`POST /api/auth/register`

Public. Creates the user, an empty profile, the two-key bundle, and an active
session in one transaction, then returns a JWT.

Request:

```json
{
  "username": "alice",
  "password": "correct-horse-battery",
  "encryptionPublicKey": "<opaque public key>",
  "identitySigningPublicKey": "<opaque public key>"
}
```

Response `201`:

```json
{
  "success": true,
  "message": null,
  "data": {
    "userId": 1,
    "username": "alice",
    "token": "<jwt>",
    "tokenType": "Bearer",
    "expiresAt": "2026-11-03T03:52:13Z"
  }
}
```

Rules:

- Username is trimmed, then must be 3-100 Unicode code points and contain no
  ISO control characters.
- Password must be 8-72 characters. BCrypt cost is 12; a password longer than 72 bytes is
  shortened with SHA-256 before BCrypt, so every character counts.
- Both public keys must be non-blank and at most 16,384 characters.
- Duplicate username returns `409`.
- Key values are stored verbatim and are never verified.

Registration creates the account and its first session. A later login revokes
that session and closes its WebSocket.

## Login

`POST /api/auth/login`

Public. One active session per user: a successful login revokes the previous
session and closes its WebSocket.

Request:

```json
{"username": "alice", "password": "correct-horse-battery"}
```

Response `200`: same `AuthResponse` shape as registration.

Failure:

- Unknown user, deleted user, wrong password, or oversized password returns the
  same `401 {"success":false,"message":"Invalid username or password"}`.
- Login deliberately does not validate username format, to avoid leaking account
  existence.

## Logout

`POST /api/auth/logout`

Requires a bearer token. Revokes the session identified by the JWT `sid` claim
and closes its WebSocket.

Response `200`:

```json
{"success": true, "message": null, "data": null}
```

Missing session information returns `401`.

## Current account

`GET /api/auth/me`

Requires a bearer token.

Response `200`:

```json
{
  "success": true,
  "message": null,
  "data": {
    "userId": 1,
    "username": "alice",
    "displayName": null,
    "createdAt": "2026-11-02T03:52:13Z"
  }
}
```

`displayName` may be null. There is no profile update endpoint and no password
reset; losing the password loses the account.

## Token details

- HS256 JWT with issuer `kiwi-server`.
- Claims: subject = user ID, `username`, `sid` = session UUID, issued-at,
  expiration.
- Default lifetime is `KIWI_TOKEN_TTL_MIN=1440` minutes.
- Every protected request verifies the signature, issuer, expiry, session row,
  and a non-deleted user.
- Logout, login, and session expiry can revoke access before the JWT expires.
- WebSocket authentication uses the same token as the `token` query parameter.
