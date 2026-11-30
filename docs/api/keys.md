# Keys

Every user has one **key bundle**: two public keys.

| Key | Purpose (for the client) |
|---|---|
| `encryptionPublicKey` | Other users encrypt data for this user with it |
| `identitySigningPublicKey` | Other users check this user's signatures with it |

The server stores both as plain text and returns them exactly as received. It
does not check that they are real keys, and it does not hold any private key.
Clients must verify keys themselves. See [Security](../security.md).

A bundle is created at registration. Use `PUT` to replace it.

## `PUT /api/keys/bundle`

Replace the signed-in user's bundle. Bearer token needed.

Request:

```json
{
  "encryptionPublicKey": "<public key text>",
  "identitySigningPublicKey": "<public key text>"
}
```

Both fields are required, not blank, and at most 16,384 characters.

Answer `200`:

```json
{
  "success": true,
  "message": null,
  "data": {
    "userId": 7,
    "encryptionPublicKey": "<public key text>",
    "identitySigningPublicKey": "<public key text>",
    "updatedAt": "2026-11-02T03:52:13.116Z"
  }
}
```

Errors: `400` for a missing, blank, or too long key.

No one is told about a changed key. Other clients see the new key the next time
they fetch it.

## `GET /api/keys/bundle/{userId}`

Get any user's bundle. Bearer token needed. Any signed-in user can read any
bundle.

Answer `200`: same shape as above.

Errors:

| Status | Message | Cause |
|---|---|---|
| `400` | Invalid user ID | `userId` is not a positive number |
| `404` | Key bundle not found | No bundle, or the user is deleted |

There is no shorter route like `/api/keys/{userId}`. Always use
`/api/keys/bundle/{userId}`.
