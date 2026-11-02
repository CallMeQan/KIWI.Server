# Key Bundle API

Routes under `/api/keys/*`. All require a bearer token.

A bundle contains exactly two opaque public keys:

- `encryptionPublicKey` for message/file encryption.
- `identitySigningPublicKey` for identity signatures.

The server performs presence and length checks only. It never trims, decodes,
parses, verifies, or logs key material. Clients are responsible for verifying
keys out of band.

## Upload or rotate

`PUT /api/keys/bundle`

Request:

```json
{
  "encryptionPublicKey": "<opaque key>",
  "identitySigningPublicKey": "<opaque key>"
}
```

Response `200`:

```json
{
  "success": true,
  "message": null,
  "data": {
    "userId": 1,
    "encryptionPublicKey": "<opaque key>",
    "identitySigningPublicKey": "<opaque key>",
    "updatedAt": "2026-11-02T03:52:13Z"
  }
}
```

Rules:

- Both fields are required and must not be blank.
- Each field is at most 16,384 characters.
- Upload is an upsert; the existing bundle is replaced.
- Values round-trip byte-for-byte.

Errors: `400` invalid keys, `401` unauthenticated.

## Fetch

`GET /api/keys/bundle/{userId}`

Canonical fetch for another user's public bundle. The alias
`GET /api/keys/{userId}` behaves identically.

Response `200`: the same `KeyBundleResponse`.

Errors:

- `400` invalid user ID.
- `404` unknown or soft-deleted user has no bundle.
- `401` unauthenticated.

## Registration interaction

Registration accepts both keys and stores them in the same transaction as the
user, profile, and session. A registration with missing or oversized keys fails
with `400` and creates nothing.

## Rotation

There is no version or history. Rotation overwrites both keys and `updatedAt`.
Clients that cached an old bundle must refetch it.
