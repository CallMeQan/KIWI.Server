# Auth

Accounts and login sessions. See [conventions](README.md) for the response
envelope and status codes.

## How sessions work

- Register and login each create a new session and return a JWT.
- A user has **one active session**. A new login or register revokes the older
  one. The older token stops working at once, and its WebSocket is closed.
- The token lives for `KIWI_TOKEN_TTL_MIN` minutes (default 1440). There is no
  refresh. Log in again after `expiresAt`.
- The token is valid only while its session is active in the database, so
  logout takes effect right away.

## `POST /api/auth/register`

Create an account with its two public keys. No login needed.

Request:

```json
{
  "username": "alice",
  "password": "correct horse battery",
  "encryptionPublicKey": "<public key text>",
  "identitySigningPublicKey": "<public key text>"
}
```

| Field | Rules |
|---|---|
| `username` | Spaces at both ends are removed. 3 to 100 characters. No control characters. Case-sensitive (`Alice` and `alice` are different). |
| `password` | 8 to 72 characters (an emoji counts as one). |
| `encryptionPublicKey` | Not blank, at most 16,384 characters. |
| `identitySigningPublicKey` | Not blank, at most 16,384 characters. |

Answer `201`:

```json
{
  "success": true,
  "message": null,
  "data": {
    "userId": 7,
    "username": "alice",
    "token": "<jwt>",
    "tokenType": "Bearer",
    "expiresAt": "2026-11-03T03:52:13Z"
  }
}
```

Errors: `400` (a rule above failed), `409` "Username already exists".

Everything (user, empty profile, key bundle, session) is saved in one
transaction.

## `POST /api/auth/login`

No login needed.

Request:

```json
{"username": "alice", "password": "correct horse battery"}
```

Answer `200`: same shape as register.

Errors: `401` "Invalid username or password". This one message is used for an
unknown user, a wrong password, a deleted user, and a password over 72 characters.

Side effect: any older active session of this user is revoked and its
WebSocket is closed.

## `POST /api/auth/logout`

Bearer token needed. Revokes the session of the token you send and closes its
WebSocket. Body is not needed.

Answer `200`:

```json
{"success": true, "message": null, "data": null}
```

## `GET /api/auth/me`

Bearer token needed. Returns the current account.

Answer `200`:

```json
{
  "success": true,
  "message": null,
  "data": {
    "userId": 7,
    "username": "alice",
    "displayName": null,
    "createdAt": "2026-11-02T03:52:13.116Z"
  }
}
```

`displayName` is `null` because no API sets it yet.

## Token contents

The token is a standard JWT (HS256).

| Claim | Value |
|---|---|
| `iss` | `kiwi-server` |
| `sub` | the user id, as text |
| `username` | the username |
| `sid` | the session id (UUID) |
| `iat`, `exp` | issue and expiry time |

Clients should treat the token as an opaque string. Use `expiresAt` from the
answer to know when to log in again.

## Wrong method

A wrong method on a known path gives `405` with the `Allow` header. An unknown
path under `/api/auth/` gives `404`.
