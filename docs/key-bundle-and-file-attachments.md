# Key Bundles and File Attachments

**Status:** Implemented.
**Contract:** `src/main/resources/schema.sql` is the source of truth.
**Plan:** `docs/key-bundle-and-file-attachments-plan.md`.

This feature adds public key bundle storage and blind ciphertext file storage.
The server never parses key material, decrypts file bytes, or learns which user
uploaded a file.

---

## 1. Endpoints

| Method | Path                        | Auth     | Success | Purpose                                 |
|--------|-----------------------------|----------|--------:|-----------------------------------------|
| `PUT`  | `/api/keys/bundle`          | Bearer   |   `200` | Replace the caller's public bundle      |
| `GET`  | `/api/keys/bundle/{userId}` | Bearer   |   `200` | Fetch another user's public bundle      |
| `GET`  | `/api/keys/{userId}`        | Bearer   |   `200` | Compatibility alias                     |
| `POST` | `/api/files/token`          | Bearer   |   `201` | Mint a single-use upload token          |
| `POST` | `/api/files`                | Delivery |   `201` | Upload opaque ciphertext                |
| `GET`  | `/api/files/{fileId}`       | Bearer   |   `200` | Download opaque ciphertext              |

Every response uses the standard envelope:

```json
{"success": true, "message": null, "data": {}}
```

`POST /api/files` is the only product route that does not accept a bearer JWT.
It accepts `Authorization: Delivery <token>` instead. Every other `/api/files`
route is protected by the normal bearer filter.

---

## 2. Key Bundles

Upload replaces all three values. The server stores the submitted strings
verbatim: no trim, Base64 decode, key parsing, or signature verification.

```http
PUT /api/keys/bundle
Authorization: Bearer <jwt>
Content-Type: application/json

{
  "identityKey": "<base64 public identity key>",
  "signedPreKey": "<base64 public signed pre-key>",
  "preKeySignature": "<base64 signature over signedPreKey>"
}
```

```json
{
  "success": true,
  "message": null,
  "data": {
    "userId": 1,
    "identityKey": "<same string>",
    "signedPreKey": "<same string>",
    "preKeySignature": "<same string>",
    "updatedAt": "2026-10-27T12:00:00Z"
  }
}
```

`GET /api/keys/bundle/{userId}` returns the same shape. A missing bundle or a
soft-deleted user returns `404`. Any authenticated user may fetch another
user's public bundle; this is required for session initiation.

There are no one-time pre-keys. X3DH uses the signed pre-key; one-time pre-keys
would need a schema change and a separate atomic-consumption design.

---

## 3. File Tokens

```http
POST /api/files/token
Authorization: Bearer <jwt>
```

```json
{
  "success": true,
  "message": null,
  "data": {
    "token": "<43-character base64url token>",
    "tokenType": "Delivery",
    "expiresAt": "2026-10-27T12:10:00Z"
  }
}
```

- The token is generated from 32 random bytes and encoded as unpadded base64url.
- The database stores only the lowercase SHA-256 hex digest (`token_hash`).
- No user ID is stored with the token.
- The default lifetime is 10 minutes.
- The token is single-use. Consumption uses one atomic
  `UPDATE ... RETURNING`; concurrent uploads cannot both succeed.
- The response uses `Cache-Control: no-store`.
- Raw tokens are returned once and are never logged.

---

## 4. Upload

```http
POST /api/files
Authorization: Delivery <token>
Content-Type: application/octet-stream

<opaque ciphertext bytes>
```

```json
{
  "success": true,
  "message": null,
  "data": {
    "fileId": 42,
    "size": 5242880
  }
}
```

- The body is raw bytes. The server does not parse it as JSON.
- The token is consumed before the body is stored.
- A declared `Content-Length` above 25 MiB returns `413` before consumption.
- A chunked or lying length is enforced by a counting stream. Over-limit and
  empty bodies leave no stored file.
- The server stores no uploader, filename, MIME type, or content hash.
- The token is burned when the body fails after consumption. Request a new token
  and retry.

---

## 5. Download

```http
GET /api/files/{fileId}
Authorization: Bearer <jwt>
```

Response headers:

```http
Content-Type: application/octet-stream
Content-Length: <ciphertext_size>
Cache-Control: no-store
X-Content-Type-Options: nosniff
Content-Disposition: attachment
```

- Any authenticated user may download any existing file ID. Files are not
  linked to conversations or users; the file key travels inside the encrypted
  `FILE_KEY` message.
- A malformed ID returns `400`.
- A missing row, missing blob, size mismatch, or unsafe stored path returns
  `404`.
- The file is streamed in chunks. The database call finishes before streaming.
- `last_downloaded_at` is set after a successful stream, only when still `NULL`.
  A failure to set it is logged and does not rewrite the response.
- Range requests and `HEAD` are out of scope.

---

## 6. Storage Layout

```text
KIWI_UPLOAD_DIR/
└── files/
    └── <uuid>.bin
```

- `file_attachments.storage_path` stores the relative path, for example
  `files/8f14e45f-ea3b-4b1e-9a0e-6c2f0c6a1b2c.bin`.
- Final names are server-generated UUIDs. Client filenames never reach the
  filesystem.
- Uploads stream to a temporary file under `files/`, move atomically to the
  final name, then insert the metadata row. A failed insert deletes the file.
- The hard cap is `26_214_400` bytes (25 MiB), matching `ck_file_size_max`.

---

## 7. Security Invariants

1. No content cryptography on the server: no `Cipher`, `Signature`,
   `KeyFactory`, or key parsing in `service/`, `http/`, `dao/`, or `delivery/`.
   `delivery/TokenHasher` is the only allowed `MessageDigest` user.
2. Key bundle strings are returned verbatim. The server does not verify the
   signed pre-key signature.
3. File bytes are copied unchanged. No MIME sniffing, hashing, previews,
   thumbnails, or malware scanning.
4. No uploader attribution. `file_attachments` has no user column and
   `delivery_tokens` has no `user_id`.
5. No conversation linkage.
6. No raw token storage and no token logging.
7. Path traversal defense: generated paths only, normalized root check,
   absolute-path and `..` rejection, symlink rejection.
8. Declared and actual sizes are both checked. Empty files are rejected.
9. File IDs are locators, not secrets. Confidentiality depends on the file key
   inside the encrypted message.
10. Error responses are generic: no SQL text, stack traces, storage paths, or
    key material.

`SecurityInvariantTest` scans the content-handling packages for forbidden
crypto imports.

---

## 8. Operational Cleanup

Automatic cleanup is not enabled. Run these manually or from an external
scheduler.

Expired delivery tokens (daily is sufficient; the schema suggests a seven-day
grace period for debugging):

```sql
DELETE FROM delivery_tokens
WHERE expires_at < now() - interval '7 days';
```

The service also exposes `DeliveryTokenService.deleteExpired(Instant cutoff)`
for a maintenance job.

Orphan file candidates (review before deleting anything):

```sql
SELECT file_id, storage_path, ciphertext_size, created_at
FROM file_attachments
WHERE last_downloaded_at IS NULL
  AND created_at < now() - interval '14 days'
ORDER BY created_at;
```

For each reviewed row, delete the blob under `KIWI_UPLOAD_DIR`, then delete the
row:

```sql
DELETE FROM file_attachments
WHERE file_id = ?;
```

Warning: “never downloaded” is a heuristic. A valid file whose message has not
been opened yet could be selected. Do not automate this until the client can
report live references. Blobs written before a crash and never inserted have no
row at all and must be found by comparing `files/` with `storage_path` values.

---

## 9. Known Gaps

- No rate limiting for token minting or uploads.
- No automatic orphan-file deletion.
- File IDs are sequential and enumerable; access control is the encrypted file
  key in the chat message.
- No one-time pre-keys.
- No `HEAD`, range, or resumable downloads.
- No per-file ACL or conversation membership check.
- No multipart uploads.
- No server-side signature verification or key parsing.

---

## 10. Manual Smoke Flow

```powershell
# Register and login first (see docs/auth/README.md).

curl.exe -i -X PUT http://localhost:8080/api/keys/bundle `
  -H "Authorization: Bearer <jwt>" `
  -H "Content-Type: application/json" `
  -d '{"identityKey":"test-identity","signedPreKey":"test-signed","preKeySignature":"test-signature"}'

curl.exe -i http://localhost:8080/api/keys/bundle/1 `
  -H "Authorization: Bearer <jwt>"

curl.exe -i -X POST http://localhost:8080/api/files/token `
  -H "Authorization: Bearer <jwt>"

curl.exe -i -X POST http://localhost:8080/api/files `
  -H "Authorization: Delivery <delivery-token>" `
  -H "Content-Type: application/octet-stream" `
  --data-binary "@sample.bin"

curl.exe -i http://localhost:8080/api/files/1 `
  -H "Authorization: Bearer <jwt>" `
  --output downloaded.bin

Get-FileHash sample.bin -Algorithm SHA256
Get-FileHash downloaded.bin -Algorithm SHA256
```

The two hashes must match. They are computed outside the server; the server
never hashes file content.
