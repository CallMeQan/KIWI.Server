# File API

Routes under `/api/files`. Files are encrypted blobs; the server never inspects
their contents.

Flow:

1. Authenticated client mints a single-use upload token.
2. Client uploads the encrypted blob with that token.
3. Recipient downloads the blob with a bearer token.
4. The file ID and key travel inside an encrypted `FILE_KEY` message.

## Mint upload token

`POST /api/files/token`

Requires a bearer token.

Response `201`:

```json
{
  "success": true,
  "message": null,
  "data": {
    "token": "<43-character base64url token>",
    "tokenType": "Delivery",
    "expiresAt": "2026-11-02T04:02:13Z"
  }
}
```

Behavior:

- Generates 32 random bytes with `SecureRandom`, encoded as unpadded base64url.
- Stores only the lowercase SHA-256 hex digest, never the raw token.
- Lifetime is 10 minutes.
- `Cache-Control: no-store`.
- The token is not bound to a user; it authorizes one upload.

## Upload file

`POST /api/files`

Authentication:

```http
Authorization: Delivery <token>
```

This exact route is public to the bearer filter because it uses a delivery
token. Other `/api/files` routes still require a bearer token.

Request body: raw encrypted bytes.

Response `201`:

```json
{
  "success": true,
  "message": null,
  "data": {
    "fileId": 42,
    "size": 2048
  }
}
```

Rules:

- The token is single-use. A used, expired, malformed, or unknown token returns
  `401 Invalid delivery token`.
- The blob must be non-empty.
- Maximum size is 26,214,400 bytes (25 MiB); larger returns `413`.
- The server creates `KIWI_UPLOAD_DIR/files`, streams the body to a temporary
  file with a hard limit, atomically moves it to a UUID filename, then inserts
  metadata.
- If metadata insertion fails, the stored blob is deleted.
- No content type is trusted or stored.

## Download file

`GET /api/files/{fileId}`

Requires a bearer token.

Response `200`:

- `Content-Type: application/octet-stream`
- `Content-Length` set to the stored size
- `Content-Disposition: attachment`
- `Cache-Control: no-store`
- `X-Content-Type-Options: nosniff`

The file is streamed from disk. On success the server best-effort updates
`last_downloaded_at`; a failure to update the timestamp does not fail the
download.

Errors: `400` invalid file ID, `401` unauthenticated, `404` missing file or
missing blob, `500` unreadable storage.

Security note: download requires authentication but does not check conversation
membership or uploader identity. File IDs are sequential. A client must treat
file IDs and keys as secrets delivered inside encrypted messages.

## Storage layout

```text
KIWI_UPLOAD_DIR/
  files/
    <uuid>.bin
```

`file_attachments.storage_path` stores `files/<uuid>.bin`. Paths are resolved
under the upload root and rejected if they escape it.

## Related

- [Database](../database.md) for `delivery_tokens` and `file_attachments`.
- [Configuration](../configuration.md) for upload limits.
