# Files

The server stores encrypted file blobs. The client encrypts the file before
upload and shares the key inside an encrypted message (a `FILE_KEY` message,
see [Messages](messages.md)). The server cannot read the file.

A file is **not** linked to a user, a conversation, or a message on the
server. The client must send the `fileId` to others inside an encrypted message.

## Upload steps

1. `POST /api/files/token` (with your Bearer token) to get a single-use token.
2. `POST /api/files` with `Authorization: Delivery <token>` and the bytes as the
   body.
3. Send the returned `fileId` (and the file key) to the other members in an
   encrypted message.

## `POST /api/files/token`

Get an upload token. Bearer token needed. No body.

Answer `201` (with `Cache-Control: no-store`):

```json
{
  "success": true,
  "message": null,
  "data": {
    "token": "q2Vx...43-characters...",
    "tokenType": "Delivery",
    "expiresAt": "2026-11-02T04:02:13.116Z"
  }
}
```

- The token has 43 characters (32 random bytes, URL-safe Base64).
- It is valid for **10 minutes** and works **once**.
- The server keeps only its hash.
- Tokens are not tied to a user.

## `POST /api/files`

Upload the encrypted bytes. **No Bearer token.** Use the delivery token:

```http
POST /api/files
Authorization: Delivery <token>
Content-Type: application/octet-stream
Content-Length: <bytes>

<raw bytes>
```

```powershell
curl.exe -X POST -H "Authorization: Delivery <token>" `
  --data-binary "@encrypted.bin" -H "Content-Type: application/octet-stream" `
  http://localhost:8081/api/files
```

Rules:

- The body is the raw bytes, not JSON.
- Maximum size: **25 MiB** (26,214,400 bytes). An empty body is not allowed.
- Send a `Content-Length` header. The server checks it first, before it uses
  up your token. If the real data is bigger than the limit, it stops reading.

Answer `201`:

```json
{"success": true, "message": null, "data": {"fileId": 88, "size": 1048576}}
```

Errors:

| Status | Message | Cause |
|---|---|---|
| `401` | Invalid delivery token | Header missing or not `Delivery <token>`, token unknown, already used, expired, or in the wrong format |
| `400` | File is empty | Zero bytes |
| `413` | File is too large | Over 25 MiB |
| `405` | Method not allowed | Not `POST` |

The token is used up as soon as it is accepted. If the upload then fails (for
example, a network error or an empty body), get a new token and try again.

The file is saved as `<KIWI_UPLOAD_DIR>/files/<random>.bin`. The server does not
keep the original file name or content type.

## `GET /api/files/{fileId}`

Download the encrypted bytes. Bearer token needed. Any signed-in user can
download any `fileId`, so the client's encryption is what keeps the content
private.

Answer `200` with the raw bytes and these headers:

```http
Content-Type: application/octet-stream
Content-Length: <bytes>
Cache-Control: no-store
X-Content-Type-Options: nosniff
Content-Disposition: attachment
```

The server remembers when a file was first downloaded (`last_downloaded_at`).

Errors: `400` "Invalid file ID", `404` "File not found". `404` also happens if
the file is missing on disk or its size does not match the database.

## Clean-up

Nothing deletes files automatically. Files that were never used, and files
from groups that were later deleted, stay on disk. See [Database](../database.md#clean-up-that-is-not-automatic).
