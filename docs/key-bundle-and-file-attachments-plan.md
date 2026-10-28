# KIWI Server — Key Bundles and File Attachments Plan

**Date:** 2026-10-27
**Status:** Stages 0–2 implemented. Stages 3–5 pending.
**Last verified:** 2026-10-28
**Scope:** Public key bundle upload/fetch and encrypted file attachment upload/download.
**Base contract:** `src/main/resources/schema.sql` is the source of truth. `MVP.md` and `docs/rebuild-stage-plan.md` are stale where they describe Oracle, one-time pre-keys, or `uploader_id`.

---

## 1. Current State

Verified in the repository on 2026-10-28:

- Build: Java 21, Gradle, Jetty 12 `ee10`, Gson, PostgreSQL JDBC, SLF4J with Logback.
- Authentication is implemented and documented in `docs/auth/README.md`.
- `AuthFilter` protects every `/api/*` route except `OPTIONS`, `/api/health`, `/api/auth/register`, and `/api/auth/login`. The `POST /api/files` exception is not wired yet (Stage 3).
- `Main` wires the auth DAOs, `AuthService`, `AuthFilter`, and `AuthServlet`.
- **Stage 0 is complete:** this document, the corrected auth README, `MVP.md` corrections, and the canonical key route decision are in place. `schema.sql` is unchanged.
- **Stage 1 is complete:** `KeyBundle`, `KeyBundleDao`/`Impl`, `KeyValidator`, `KeyService`/`Impl`, request/response DTOs, the view mapper, and `KeyBundleServlet` are implemented and wired in `Main`.
- **Stage 2 is complete at the service layer:** `FileAttachment`, `FileAttachmentDao`/`Impl`, `FileUtil`, and `FileService`/`Impl` exist with unit and PostgreSQL integration tests. `Main` creates `<KIWI_UPLOAD_DIR>/files` but does not yet wire `FileService`.
- **Stages 3–5 are not implemented:** there is no delivery-token DAO/service, no `POST /api/files/token`, no `FileServlet`, and no `docs/key-bundle-and-file-attachments.md`.
- `schema.sql` already contains `key_bundles`, `file_attachments`, and `delivery_tokens`.
- The full test suite passes against PostgreSQL when `KIWI_TEST_DB_*` values are set.

---

## 2. Contract Gaps and Resolutions

These are the places where the old documents and the current schema disagree. The resolution below is binding for this feature.

### 2.1 The schema has no one-time pre-keys

`key_bundles` currently has only:

- `user_id`
- `identity_key`
- `signed_pre_key`
- `pre_key_signature`
- `updated_at`

There is no `one_time_pre_keys` column and no `one_time_pre_keys` table. `MVP.md` describes a JSON array plus a consume endpoint, but that contract is stale.

Resolution:

- This feature stores and returns the three public key values only.
- There is no `POST /api/keys/consume/{userId}` endpoint.
- X3DH session initiation uses the signed pre-key. One-time pre-keys are optional in X3DH, so this is functionally valid, though it gives less forward secrecy against signed-pre-key compromise.
- Adding one-time pre-keys later requires a schema migration and a separate atomic-consumption design. It is not part of this plan.

### 2.2 `file_attachments` has no uploader column

The schema intentionally removed `uploader_id`. The table stores only:

- `file_id`
- `storage_path`
- `ciphertext_size`
- `created_at`
- `last_downloaded_at`

The table comment says uploads use `delivery_tokens`, so the server does not persistently learn who uploaded a file.

Resolution:

- File upload is authorized by a single-use delivery token, not by a JWT.
- The delivery token is minted by an authenticated endpoint, but the database stores only its SHA-256 hash, with no `user_id`.
- The server transiently knows which account requested a token. It does not store that link.
- If strict request-time anonymity is required later, token issuance needs a different design. That is out of scope.

### 2.3 The existing key route does not match the old contract

The stub uses `GET /api/keys/{userId}`. `MVP.md` uses `GET /api/keys/bundle/{userId}`.

Resolution:

- Canonical route: `GET /api/keys/bundle/{userId}`.
- Compatibility alias: `GET /api/keys/{userId}`. The alias is retained because the existing stub and an auth integration test already target it. Both routes call the same handler.
- Remove the alias only after the client has migrated.

### 2.4 The current `KeyBundleServlet` bypasses the layering rules

The stub calls `Database` directly and returns servlet errors. That does not match the established `controller -> service -> DAO` flow.

Resolution:

- Replace the stub completely.
- The servlet depends on `KeyService`, never on `Database` or `KeyBundleDao`.
- Errors use the existing `ApiException` hierarchy and the uniform JSON envelope.

### 2.5 File identifiers are sequential and discoverable

`file_id` is a `BIGINT` identity. Any authenticated user can download any valid file ID. The contract says downloads are not restricted to conversation members.

Resolution:

- Keep the schema unchanged.
- Treat `fileId` as a locator, not a secret. The file key travels inside the encrypted chat message, so a downloaded blob is useless without the message.
- Do not add a per-file ACL or a conversation link; either would give the server information it must not have.
- Document that file IDs are enumerable and that the ciphertext/key separation is the access control.

### 2.6 File cleanup risk

`file_attachments.last_downloaded_at` supports garbage collection, but the schema itself warns that “never downloaded” is only a heuristic. A valid file whose message has not been opened could be deleted.

Resolution:

- Implement safe cleanup for expired delivery tokens.
- Do not implement automatic file deletion in this feature. Provide the documented manual SQL from the schema and mark automatic orphan GC as a follow-up.
- This avoids destroying valid ciphertext while the feature is still new.

---

## 3. Decisions

1. **No schema change.** `key_bundles`, `file_attachments`, and `delivery_tokens` already exist and are sufficient.
2. **PostgreSQL only.** The running stack is PostgreSQL; no Oracle syntax or driver work.
3. **Public keys are opaque strings.** The server does not Base64-decode, parse, validate, verify, or log key material. The client verifies the signed pre-key signature.
4. **One bundle per user.** Upload is a full replacement using `INSERT ... ON CONFLICT ... DO UPDATE`.
5. **No one-time pre-key consumption.** See §2.1.
6. **Uploads are blind.** A file upload is authorized by a single-use delivery token. No `uploader_id` is stored.
7. **Downloads require a bearer JWT.** Any authenticated user may download. This follows the existing MVP contract.
8. **File bytes are opaque.** The server never decrypts, sniffs, hashes, previews, or stores client filenames or MIME types.
9. **Hard file cap: 25 MiB (26,214,400 bytes).** This matches `ck_file_size_max` in the schema. Empty files are rejected because `ck_file_size_positive` requires a positive size.
10. **Disk paths are server-generated.** Final paths use `files/<uuid>.bin` under `KIWI_UPLOAD_DIR`. Client filenames never reach the filesystem.
11. **Atomic storage sequence.** Stream to a temp file, move to the final path, then insert the metadata row. Delete the file if the insert fails.
12. **SHA-256 is allowed only for delivery-token hashing.** It is not used on key material or file content.
13. **Delivery tokens are short-lived and single-use.** Default TTL is 10 minutes. Raw tokens are returned once and never stored.
14. **No automatic orphan-file deletion.** Document the risk and keep the cleanup manual.
15. **The existing authentication model is unchanged.** No new login path, no multi-device support, no refresh token.

---

## 4. API Contract

### 4.1 Envelope and authentication

Every response uses the existing envelope:

```json
{"success": true, "message": null, "data": {}}
```

Protected routes require:

```http
Authorization: Bearer <jwt>
```

The upload route is the only product route that does not accept a JWT. It accepts a delivery token instead:

```http
Authorization: Delivery <token>
```

### 4.2 Endpoint summary

| Method | Path                        | Auth     | Success | Purpose                                 |
|--------|-----------------------------|----------|--------:|-----------------------------------------|
| `PUT`  | `/api/keys/bundle`          | Bearer   |   `200` | Replace the caller's public bundle      |
| `GET`  | `/api/keys/bundle/{userId}` | Bearer   |   `200` | Fetch another user's public bundle      |
| `GET`  | `/api/keys/{userId}`        | Bearer   |   `200` | Compatibility alias for the route above |
| `POST` | `/api/files/token`          | Bearer   |   `201` | Mint a single-use upload token          |
| `POST` | `/api/files`                | Delivery |   `201` | Upload opaque ciphertext                |
| `GET`  | `/api/files/{fileId}`       | Bearer   |   `200` | Download opaque ciphertext              |

`POST /api/files` is the only path that bypasses the bearer filter. The filter must allow exactly `POST /api/files`, not every method under `/api/files/*`.

### 4.3 Upload a key bundle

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

Response `200`:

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

Rules:

- The caller's user ID comes from `AuthFilter`, never from the body.
- Upload is a full replace. Re-uploading with a new signed pre-key rotates it.
- Each value is required, non-blank, and at most 16,384 characters. The signature may be at most 32,768 characters.
- Values are stored verbatim. Do not trim, normalize, decode, or re-encode them.
- The server does not verify the signature and does not inspect the key format. That is client-side work.
- `updatedAt` is generated by PostgreSQL and returned exactly.
- A user may upload only their own bundle.

### 4.4 Fetch a key bundle

```http
GET /api/keys/bundle/{userId}
Authorization: Bearer <jwt>
```

Response `200` has the same `data` shape as §4.3, with the target user's ID.

Rules:

- Fetching never mutates the bundle and never consumes anything.
- A missing bundle returns `404`.
- A missing or soft-deleted target user returns `404`. Do not distinguish these cases in the response.
- Any authenticated user may fetch any other user's public bundle. This is required for session initiation.
- The compatibility alias `GET /api/keys/{userId}` behaves identically.

### 4.5 Mint an upload token

```http
POST /api/files/token
Authorization: Bearer <jwt>
```

Response `201`:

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

Rules:

- The raw token is generated from at least 32 random bytes.
- Only the lowercase SHA-256 hex digest is stored in `delivery_tokens.token_hash`.
- No user ID is stored with the token.
- Default lifetime is 10 minutes.
- The raw token is returned once. It is never logged and cannot be retrieved again.
- The token is single-use. Consuming it sets `used_at`.
- The response must use `Cache-Control: no-store`.
- The endpoint requires a valid JWT. Rate limiting is not implemented; see §13.

### 4.6 Upload a file

```http
POST /api/files
Authorization: Delivery <token>
Content-Type: application/octet-stream

<opaque ciphertext bytes>
```

Response `201`:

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

Rules:

- The body is raw bytes. Do not parse it as JSON.
- `Content-Type` may be absent; the server treats the body as opaque. Clients should send `application/octet-stream`.
- The token is consumed atomically before the body is stored.
- Maximum size is 25 MiB. Empty files are rejected.
- A declared `Content-Length` above the maximum returns `413` before the token is consumed.
- A chunked or lying length is enforced by a counting stream. If the actual size exceeds the maximum, return `413`, delete the temp file, and leave no orphan.
- A missing, malformed, expired, or already-used token returns `401` with a generic message.
- The response contains only the generated file ID and the byte count. It never contains the storage path, uploader identity, filename, MIME type, or a content hash.
- The server must not log the raw token, request body, or key material.

### 4.7 Download a file

```http
GET /api/files/{fileId}
Authorization: Bearer <jwt>
```

Response `200`:

```http
Content-Type: application/octet-stream
Content-Length: <ciphertext_size>
Cache-Control: no-store
X-Content-Type-Options: nosniff
Content-Disposition: attachment
```

The body is the exact-stored byte sequence.

Rules:

- Any authenticated user may download any existing file ID. Membership is not checked because the schema deliberately does not link files to conversations or users.
- A malformed ID returns `400`.
- A missing row, missing file, or size mismatch returns `404`.
- A path that resolves outside `KIWI_UPLOAD_DIR` is rejected. Treat it as `404`, not `500`, to avoid leaking storage details.
- Stream in chunks. Do not load the whole file into memory.
- Update `last_downloaded_at` after a successful stream, only when it is still `NULL`. If the update fails after the response is committed, log it and do not try to rewrite the response.
- Range requests, `HEAD`, and resumable downloads are out of scope.

### 4.8 Error statuses

| Status | Cases                                                                            |
|-------:|----------------------------------------------------------------------------------|
|  `400` | Missing/invalid key fields, malformed file ID, empty file, invalid JSON          |
|  `401` | Missing/expired/revoked JWT; missing, malformed, expired, or used delivery token |
|  `404` | Bundle, target user, file row, or file blob not found                            |
|  `405` | Wrong HTTP method; response includes `Allow`                                     |
|  `409` | Reserved for future conflicts; not expected in this feature                      |
|  `413` | JSON body over 1 MiB, file over 25 MiB                                           |
|  `500` | Unexpected storage or database failure; generic message only                     |

For delivery-token failures, use `401` without a `WWW-Authenticate: Bearer` header. A new `InvalidDeliveryTokenException` keeps the existing `UnauthorizedException` behavior from emitting a misleading Bearer challenge.

### 4.9 Client flow

Key bundle:

```text
first login
  -> generate identity key pair, signed pre-key, and signature on the client
  -> PUT /api/keys/bundle
  -> later: GET /api/keys/bundle/{peerId}
  -> verify the signed pre-key signature on the client
  -> perform X3DH with the signed pre-key
```

File attachment:

```text
sender
  -> encrypt file with a random file key on the client
  -> POST /api/files/token                  (JWT)
  -> POST /api/files                        (Delivery token + ciphertext)
  -> receive fileId
  -> send FILE_KEY message containing fileId + file key, encrypted to recipients
recipient
  -> receive and decrypt FILE_KEY message
  -> GET /api/files/{fileId}                (JWT)
  -> decrypt the downloaded ciphertext with the file key
```

The server never sees the file key, the plaintext, the filename, or the conversation that references the file.

---

## 5. Data Model and Queries

No schema changes are required. The feature uses these existing tables.

### 5.1 `key_bundles`

```sql
CREATE TABLE key_bundles
(
    user_id           BIGINT PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    identity_key      TEXT        NOT NULL,
    signed_pre_key    TEXT        NOT NULL,
    pre_key_signature TEXT        NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

Upsert:

```sql
INSERT INTO key_bundles (user_id, identity_key, signed_pre_key, pre_key_signature)
VALUES (?, ?, ?, ?)
ON CONFLICT (user_id) DO UPDATE
SET identity_key      = EXCLUDED.identity_key,
    signed_pre_key    = EXCLUDED.signed_pre_key,
    pre_key_signature = EXCLUDED.pre_key_signature,
    updated_at        = now()
RETURNING user_id, identity_key, signed_pre_key, pre_key_signature, updated_at;
```

Fetch:

```sql
SELECT kb.user_id, kb.identity_key, kb.signed_pre_key,
       kb.pre_key_signature, kb.updated_at
FROM key_bundles kb
JOIN users u ON u.id = kb.user_id
WHERE kb.user_id = ?
  AND u.deleted_at IS NULL;
```

### 5.2 `file_attachments`

```sql
CREATE TABLE file_attachments
(
    file_id            BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    storage_path       VARCHAR(512) NOT NULL,
    ciphertext_size    BIGINT       NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_downloaded_at TIMESTAMPTZ,
    CONSTRAINT ck_file_size_positive CHECK (ciphertext_size > 0),
    CONSTRAINT ck_file_size_max CHECK (ciphertext_size <= 26214400)
);
```

Insert:

```sql
INSERT INTO file_attachments (storage_path, ciphertext_size)
VALUES (?, ?)
RETURNING file_id, created_at;
```

Fetch:

```sql
SELECT file_id, storage_path, ciphertext_size, created_at, last_downloaded_at
FROM file_attachments
WHERE file_id = ?;
```

Mark downloaded:

```sql
UPDATE file_attachments
SET last_downloaded_at = now()
WHERE file_id = ?
  AND last_downloaded_at IS NULL;
```

Delete on compensation:

```sql
DELETE FROM file_attachments WHERE file_id = ?;
```

### 5.3 `delivery_tokens`

```sql
CREATE TABLE delivery_tokens
(
    token_hash TEXT PRIMARY KEY,
    issued_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    used_at    TIMESTAMPTZ,
    CONSTRAINT ck_delivery_tokens_expiry CHECK (expires_at > issued_at),
    CONSTRAINT ck_delivery_tokens_hash_hex CHECK (token_hash ~ '^[0-9a-f]{64}$')
);
```

Insert:

```sql
INSERT INTO delivery_tokens (token_hash, expires_at)
VALUES (?, ?);
```

Atomic consume:

```sql
UPDATE delivery_tokens
SET used_at = now()
WHERE token_hash = ?
  AND used_at IS NULL
  AND expires_at > now()
RETURNING token_hash;
```

Cleanup:

```sql
DELETE FROM delivery_tokens
WHERE expires_at < ?;
```

The consume statement is the concurrency guard. Never implement it as a `SELECT` followed by a separate `UPDATE`.

### 5.4 Indexes

The existing schema already has:

- `idx_files_orphan_candidate` on `(created_at)` where `last_downloaded_at IS NULL`
- `idx_delivery_tokens_expiry` on `(expires_at)` where `used_at IS NULL`

No new index is required for this feature.

---

## 6. Code Layout

New and changed files, following the existing `interface + Impl` and constructor-injection style:

```text
src/main/java/com/kiwi/server/
├── Main.java                              # wire DAOs -> services -> servlets
├── config/
│   └── AppConfig.java                     # existing; no new required settings
├── model/
│   ├── KeyBundle.java
│   └── FileAttachment.java
├── dao/
│   ├── KeyBundleDao.java
│   ├── KeyBundleDaoImpl.java
│   ├── FileAttachmentDao.java
│   ├── FileAttachmentDaoImpl.java
│   ├── DeliveryTokenDao.java
│   └── DeliveryTokenDaoImpl.java
├── service/
│   ├── KeyService.java
│   ├── KeyServiceImpl.java
│   ├── FileService.java
│   ├── FileServiceImpl.java
│   ├── FileDownload.java
│   └── KeyValidator.java
├── delivery/
│   ├── DeliveryTokenService.java
│   ├── DeliveryTokenServiceImpl.java
│   ├── IssuedDeliveryToken.java
│   └── TokenHasher.java
├── dto/
│   ├── KeyBundleRequest.java
│   ├── KeyBundleResponse.java
│   ├── DeliveryTokenResponse.java
│   └── FileUploadResponse.java
├── view/
│   └── KeyViewMapper.java
├── http/
│   ├── KeyBundleServlet.java              # replace stub
│   └── FileServlet.java                   # new
├── exception/
│   └── InvalidDeliveryTokenException.java
└── util/
    └── FileUtil.java
```

`Main` remains the only composition root. Servlets depend on service interfaces. Services depend on DAO interfaces. `KeyBundleServlet` no longer receives `Database`.

### 6.1 Model rules

- Classic POJOs with private fields and getters/setters. No records for API-facing models.
- `KeyBundle` fields: `userId`, `identityKey`, `signedPreKey`, `preKeySignature`, `updatedAt`.
- `FileAttachment` fields: `fileId`, `storagePath`, `ciphertextSize`, `createdAt`, `lastDownloadedAt`.
- Timestamps map `TIMESTAMPTZ` to `Instant` through `OffsetDateTime`.
- No model is serialized directly to a response.

### 6.2 DAO interfaces

```java
interface KeyBundleDao {
    KeyBundle upsert(KeyBundle bundle);
    Optional<KeyBundle> findByUserId(long userId);
}

interface FileAttachmentDao {
    FileAttachment insert(FileAttachment attachment);
    Optional<FileAttachment> findById(long fileId);
    boolean markDownloaded(long fileId);
    boolean deleteById(long fileId);
}

interface DeliveryTokenDao {
    void insert(String tokenHash, Instant issuedAt, Instant expiresAt);
    boolean consume(String tokenHash);
    int deleteExpired(Instant cutoff);
}
```

Rules:

- Use `PreparedStatement` everywhere.
- Use `RETURNING` for generated IDs and timestamps.
- DAOs throw `DataAccessException` for unexpected SQL failures.
- No connection is held while an HTTP response is being written or while a file is streamed.
- `DeliveryTokenDao.consume` must use the single atomic `UPDATE ... RETURNING` statement.

### 6.3 Services

```java
interface KeyService {
    KeyBundle upload(long userId, String identityKey,
                     String signedPreKey, String preKeySignature);
    KeyBundle get(long targetUserId);
}

interface FileService {
    FileAttachment store(InputStream body, long declaredLength);
    FileDownload open(long fileId);
    void markDownloaded(long fileId);
}
```

`DeliveryTokenService`:

```java
interface DeliveryTokenService {
    IssuedDeliveryToken issue();
    boolean consume(String rawToken);
    int deleteExpired(Instant cutoff);
}
```

### 6.4 Servlet responsibilities

`KeyBundleServlet`:

- Parse `/bundle`, `/bundle/{id}`, and the compatibility `/{id}` path.
- Read the authenticated user ID from `AuthFilter.ATTRIBUTE_USER_ID`.
- Call `KeyService`.
- Map to DTOs and write the envelope.
- Return `405` with `Allow` for wrong methods.

`FileServlet`:

- Route `POST /api/files/token`, `POST /api/files`, and `GET /api/files/{fileId}`.
- Extract the delivery token from the `Authorization: Delivery <token>` header for upload.
- Use `FileService` for storage, streaming, and metadata.
- Never call `Database` directly.
- Never log raw tokens, key material, file bytes, or storage paths.

### 6.5 `Main` wiring

Add:

- `KeyBundleDao` -> `KeyService` -> `KeyBundleServlet`
- `FileAttachmentDao` + `FileUtil` -> `FileService` -> `FileServlet`
- `DeliveryTokenDao` + `TokenHasher` -> `DeliveryTokenService`

`Main` also ensures `KIWI_UPLOAD_DIR/files` exists at boot. Failure to create the directory aborts startup.

### 6.6 `AuthFilter` change

Add one method-aware public route:

```text
POST /api/files
```

Everything else under `/api/files/*` remains protected:

- `POST /api/files/token` requires a JWT.
- `GET /api/files/{fileId}` requires a JWT.
- `GET /api/files` is not public.
- `POST /api/files/` (trailing slash) is not public.

Do not add `/api/files/*` to the public set.

### 6.7 `HttpUtil` addition

Add:

```java
public static String extractDeliveryToken(HttpServletRequest request);
```

It accepts `Authorization: Delivery <token>` case-insensitively and returns `null` for malformed or empty values. Do not reuse the bearer parser for uploads.

### 6.8 Validation

`KeyValidator`:

- `identityKey`, `signedPreKey`: required, non-blank, at most 16,384 characters.
- `preKeySignature`: required, non-blank, at most 32,768 characters.
- Reject control characters only if needed for logging safety; do not otherwise inspect the value.
- Do not trim the stored value.

`FileService`:

- Reject `declaredLength > MAX_FILE_BYTES` before reading.
- Count actual bytes through a buffer loop.
- Reject zero bytes.
- Reject actual bytes over the maximum.
- Never inspect the bytes.

`DeliveryTokenService`:

- Generate 32 random bytes with `SecureRandom`.
- Encode with `Base64.getUrlEncoder().withoutPadding()`.
- Hash the exact UTF-8 token string with SHA-256.
- Format the digest as lowercase hex.
- Reject malformed tokens before hitting the database.
- Never log the raw token or the hash.

`FileUtil`:

- `resolveUnderRoot(Path root, String relativePath)`:
  - reject absolute paths and `..` traversal;
  - resolve, normalize, and verify the result starts with the normalized absolute root;
  - reject symlinks where possible.
- `createTempFile(Path filesDir)`.
- `moveAtomically(Path temp, Path target)`.
- `deleteQuietly(Path path)`.
- `streamWithLimit(InputStream in, OutputStream out, long maxBytes)` returns the byte count or throws `PayloadTooLargeException`.

---

## 7. Flows

### 7.1 Key bundle upload

```text
AuthFilter verifies JWT -> sets authUserId
  -> KeyBundleServlet reads JSON
  -> KeyValidator checks presence and length only
  -> KeyService.upload(authUserId, ...)
  -> KeyBundleDao.upsert(...)
  -> commit
  -> KeyViewMapper -> KeyBundleResponse
  -> 200 envelope
```

No transaction spans more than the single upsert. The upsert is atomic on its own.

### 7.2 Key bundle fetch

```text
AuthFilter verifies JWT
  -> KeyBundleServlet parses target userId
  -> KeyService.get(targetUserId)
  -> KeyBundleDao.findByUserId (join users, exclude soft-deleted)
  -> 404 if absent
  -> 200 envelope
```

Fetch does not consume, update, or lock anything.

### 7.3 Delivery token mint

```text
AuthFilter verifies JWT
  -> FileServlet routes POST /api/files/token
  -> DeliveryTokenService.issue()
       SecureRandom 32 bytes -> raw token
       SHA-256(raw) -> hex hash
       now, now + 10 minutes
       DeliveryTokenDao.insert(hash, issuedAt, expiresAt)
  -> 201 {token, tokenType, expiresAt}
```

The user ID is not written to the token row. The service does not need it.

### 7.4 File upload

```text
POST /api/files with Authorization: Delivery <token>
  -> AuthFilter allows only this exact route/method
  -> FileServlet extracts delivery token
  -> reject declared Content-Length > 25 MiB with 413
  -> DeliveryTokenService.consume(raw)
       atomic UPDATE ... WHERE used_at IS NULL AND expires_at > now()
       no row -> 401
  -> FileService.store(request.getInputStream(), declaredLength)
       create temp file under <uploadDir>/files
       buffer loop with byte count and max check
       zero bytes -> 400
       > max -> 413
       move temp to files/<uuid>.bin
       FileAttachmentDao.insert(relativePath, size)
       on insert failure -> delete final file, rethrow
  -> 201 {fileId, size}
```

Failure matrix:

| Failure                                   | Result            | Cleanup                           |
|-------------------------------------------|-------------------|-----------------------------------|
| Declared length too large                 | `413`             | Token not consumed                |
| Missing/expired/used token                | `401`             | None                              |
| Actual stream too large                   | `413`             | Delete temp; token stays consumed |
| Zero bytes                                | `400`             | Delete temp; token stays consumed |
| Move fails                                | `500`             | Delete temp                       |
| DB insert fails                           | `500`             | Delete final file                 |
| Client disconnects mid-stream             | connection closed | Delete temp in `finally`          |
| Process crashes after move, before insert | unknown           | Orphan file; manual cleanup       |

The token is intentionally burned if the body fails after consumption. The client requests a new token and retries.

### 7.5 File download

```text
AuthFilter verifies JWT
  -> FileServlet parses fileId
  -> FileAttachmentDao.findById
  -> 404 if absent
  -> FileUtil.resolveUnderRoot(uploadDir, storagePath)
  -> reject traversal or symlink
  -> verify regular file and size == ciphertext_size
  -> set headers
  -> stream file in chunks
  -> markDownloaded(fileId) best effort
  -> 200
```

The metadata query finishes before streaming. No database connection is held during the file copy.

---

## 8. Security and Blind-Relay Invariants

These rules must hold and should be checked in review and tests.

1. **No content cryptography on the server.** No `Cipher`, `Signature`, `KeyFactory`, or public/private key parsing in `service/`, `http/`, `dao/`, or `delivery/`.
2. **No key inspection.** Key bundle strings are stored and returned verbatim. The server does not decode Base64, validate key lengths inside the value, or verify signatures.
3. **No file inspection.** File bytes are copied unchanged. The server does not sniff MIME, extract metadata, generate thumbnails, scan for malware, or compute a content hash.
4. **No uploader attribution.** `file_attachments` has no user column. Delivery tokens store only a hash and no `user_id`.
5. **No conversation linkage.** Files are not linked to messages or conversations. The `FILE_KEY` message is the only link, and it is encrypted.
6. **No raw token storage.** Only the SHA-256 hex digest is stored. Raw tokens are returned once.
7. **Single-use tokens.** Consumption is one atomic `UPDATE ... RETURNING`. Concurrent uploads must not both succeed.
8. **No token logging.** Logs may contain status, file ID, size, and user ID; never the raw token, token hash, key material, ciphertext, or file bytes.
9. **Path traversal defense.** Generated paths only. Resolve under the upload root, normalize, reject absolute paths, `..`, and symlinks.
10. **Size limit.** Declared and actual sizes are both checked against 25 MiB. Empty files are rejected.
11. **Public keys only.** The server cannot tell whether a client uploaded a private key. The client contract must require public keys; the server must not add key parsing to enforce it.
12. **No server-side verification.** The recipient verifies the signed pre-key signature. The server is not a trust authority.
13. **Error responses are generic.** No SQL text, stack traces, storage paths, or key material.
14. **File IDs are not secrets.** Document that any authenticated user can download a blob if they know the ID. Confidentiality depends on the file key inside the encrypted message.

---

## 9. Stage Plan

Do not start a stage until the previous gate passes.

Implementation progress:

- [x] Stage 0 — Contract cleanup and scaffolding
- [x] Stage 1 — Key bundles
- [x] Stage 2 — File storage core
- [ ] Stage 3 — Delivery tokens
- [ ] Stage 4 — File HTTP endpoints
- [ ] Stage 5 — Hardening, cleanup, and documentation

### Stage 0 — Contract cleanup and scaffolding

**Deliverables**

- Add `docs/key-bundle-and-file-attachments-plan.md` (this document).
- Add a short note to `docs/auth/README.md` that file uploads now use delivery tokens; remove the blanket “delivery tokens are out of scope” line or narrow it to sealed-sender messages.
- Add `MAX_FILE_BYTES = 26_214_400` and the `files` subdirectory creation plan.
- Decide and document that `GET /api/keys/bundle/{userId}` is canonical and `/api/keys/{userId}` is an alias.
- Confirm `schema.sql` is applied to the test database and all nine tables exist.
- Update `MVP.md`.

**Gate**

- No code behavior changes yet.
- The plan and the schema agree on key bundle fields, file fields, and token storage.
- `.\gradlew.bat test` still passes.

### Stage 1 — Key bundles

**Deliverables**

- `KeyBundle` model.
- `KeyBundleDao` / `KeyBundleDaoImpl`.
- `KeyValidator`.
- `KeyService` / `KeyServiceImpl`.
- `KeyBundleRequest`, `KeyBundleResponse`, `KeyViewMapper`.
- Replace `KeyBundleServlet` with the layered implementation.
- Wire `Main`.
- Unit tests for validation and mapping.
- Env-gated integration tests for upsert/fetch/404.

**Gate**

- `PUT /api/keys/bundle` stores exactly the submitted strings.
- `GET /api/keys/bundle/{userId}` returns exactly those strings and the same `updatedAt`.
- A second upload replaces all three values.
- Missing bundle and soft-deleted user return `404`.
- Missing token returns `401`.
- Wrong method returns `405` with `Allow`.
- No one-time pre-key code exists.
- No `Cipher`, `Signature`, or `KeyFactory` import exists in the new code.

### Stage 2 — File storage core

**Deliverables**

- `FileAttachment` model.
- `FileAttachmentDao` / `FileAttachmentDaoImpl`.
- `FileUtil` with safe resolution, temp file creation, atomic move, quiet delete, and limited copy.
- `FileService` / `FileServiceImpl` with constructor-injected `maxBytes` and upload root.
- Unit tests with a temporary directory and a fake/real DAO.
- Env-gated integration test for metadata insert/find/mark/delete.

**Gate**

- A 5 MiB random byte stream round-trips byte-identically through the service layer.
- The stored path is relative, under `files/`, and contains no client filename.
- A stream over the limit leaves no temp or final file.
- A DB insert failure deletes the written file.
- A missing file is reported as not found.
- Path traversal from a corrupted `storage_path` is rejected.

### Stage 3 — Delivery tokens

**Deliverables**

- `DeliveryTokenDao` / `DeliveryTokenDaoImpl`.
- `TokenHasher`.
- `DeliveryTokenService` / `DeliveryTokenServiceImpl`.
- `IssuedDeliveryToken`.
- `InvalidDeliveryTokenException`.
- `POST /api/files/token` route.
- `AuthFilter` method-aware public route for `POST /api/files`.
- `HttpUtil.extractDeliveryToken`.
- Unit tests for token format and hashing.
- Env-gated integration tests for insert, consume, expiry, and concurrency.

**Gate**

- Minting requires a valid JWT.
- The response token is 43 base64url characters and is not stored in the database.
- The database contains a 64-character lowercase hex hash and no raw token.
- The first consume succeeds; the second returns false and leaves one `used_at` value.
- Sixteen concurrent consumes of one token produce exactly one success.
- Expired tokens cannot be consumed.
- No user ID is inserted into `delivery_tokens`.

### Stage 4 — File HTTP endpoints

**Deliverables**

- `FileServlet` with `POST /api/files/token`, `POST /api/files`, and `GET /api/files/{fileId}`.
- `DeliveryTokenResponse` and `FileUploadResponse`.
- `Main` wiring for `FileService` and `DeliveryTokenService`.
- `AuthFilter` tests proving only `POST /api/files` is public.
- Integration tests for the full upload/download flow.

**Gate**

- `POST /api/files/token` returns `201` with `Cache-Control: no-store`.
- `POST /api/files` with a valid token returns `201`; the disk file is byte-identical to the request body.
- The DB row contains only `storage_path`, `ciphertext_size`, `created_at`, and `last_downloaded_at`.
- Reusing the token returns `401`.
- Uploading without a token, with a malformed token, or with an expired token returns `401`.
- Uploading more than 25 MiB returns `413` and leaves no file.
- Uploading zero bytes returns `400` and leaves no file.
- `GET /api/files/{fileId}` with a JWT streams the exact bytes.
- A missing row or missing blob returns `404`.
- A corrupted path is rejected.
- A successful download sets `last_downloaded_at`.
- Unauthenticated `GET /api/files/{fileId}` returns `401`.
- Unauthenticated `POST /api/files/token` returns `401`.

### Stage 5 — Hardening, cleanup, and documentation

**Deliverables**

- Token expiry cleanup method and a documented operational schedule.
- Manual orphan-file cleanup SQL in the documentation.
- Security invariant source scan.
- Logging review.
- Update `docs/auth/README.md` and add a dedicated feature README if needed.
- Full acceptance run against PostgreSQL.

**Gate**

- `.\gradlew.bat clean test` passes.
- Integration tests run against a real PostgreSQL instance, not skipped.
- No raw token, key material, or file bytes appear in logs.
- No content crypto imports exist outside the allowed token hasher.
- The manual smoke flow works from a clean checkout.

---

## 10. Test Matrix

| Area                     | No DB | PostgreSQL | Notes                                     |
|--------------------------|------:|-----------:|-------------------------------------------|
| Key validation           |   Yes |         No | Missing, blank, oversized, no trim        |
| Key bundle upsert        |    No |        Yes | Exact strings, replacement, `updatedAt`   |
| Key bundle fetch         |    No |        Yes | Own/other user, missing, soft-deleted     |
| Key route auth           |   Yes |        Yes | Missing/tampered token, wrong method      |
| File path safety         |   Yes |         No | `..`, absolute path, symlink, root escape |
| Limited copy             |   Yes |         No | Exact limit, over limit, zero bytes       |
| File metadata DAO        |    No |        Yes | Insert, find, mark, delete                |
| Token generation         |   Yes |         No | 32 bytes, base64url, 43 chars             |
| Token hashing            |   Yes |         No | Lowercase 64-char hex, no raw token       |
| Token consume            |    No |        Yes | First success, replay failure             |
| Token concurrency        |    No |        Yes | 16 threads, exactly one success           |
| Token expiry             |    No |        Yes | Expired token rejected                    |
| File upload/download     |    No |        Yes | 5 MiB random bytes, SHA-256 equality      |
| File size limit          |    No |        Yes | Declared and actual over-limit            |
| File cleanup             |    No |        Yes | DB insert failure deletes file            |
| Auth filter route matrix |   Yes |         No | Only `POST /api/files` public             |
| Security scan            |   Yes |         No | No content crypto or key parsing          |

Integration tests read:

- `KIWI_TEST_DB_URL`
- `KIWI_TEST_DB_USER`
- `KIWI_TEST_DB_PASSWORD`

They use a dedicated test database or schema and clean up only their own rows. When the variables are absent, tests skip with an explicit message. The final acceptance run must use a real PostgreSQL instance.

Manual smoke flow:

```powershell
# Register and login first (see docs/auth/README.md).

# Upload a bundle
curl.exe -i -X PUT http://localhost:8080/api/keys/bundle `
  -H "Authorization: Bearer <jwt>" `
  -H "Content-Type: application/json" `
  -d '{"identityKey":"test-identity","signedPreKey":"test-signed","preKeySignature":"test-signature"}'

# Fetch the bundle
curl.exe -i http://localhost:8080/api/keys/bundle/1 `
  -H "Authorization: Bearer <jwt>"

# Mint an upload token
curl.exe -i -X POST http://localhost:8080/api/files/token `
  -H "Authorization: Bearer <jwt>"

# Upload a file (replace <delivery-token>)
curl.exe -i -X POST http://localhost:8080/api/files `
  -H "Authorization: Delivery <delivery-token>" `
  -H "Content-Type: application/octet-stream" `
  --data-binary "@sample.bin"

# Download it
curl.exe -i http://localhost:8080/api/files/1 `
  -H "Authorization: Bearer <jwt>" `
  --output downloaded.bin
```

Compare the hashes outside the server:

```powershell
Get-FileHash sample.bin -Algorithm SHA256
Get-FileHash downloaded.bin -Algorithm SHA256
```

---

## 11. Acceptance Criteria

1. `schema.sql` remains unchanged; the feature uses the existing `key_bundles`, `file_attachments`, and `delivery_tokens` tables.
2. `PUT /api/keys/bundle` stores the three public values exactly as submitted, with no trim or decode.
3. `GET /api/keys/bundle/{userId}` returns the same values byte-for-byte and the stored `updatedAt`.
4. A second bundle upload replaces all three values and advances `updatedAt`.
5. A missing bundle or soft-deleted target user returns `404`.
6. There is no one-time pre-key storage or consume endpoint, and the documentation explains why.
7. `POST /api/files/token` requires a JWT and returns a 43-character single-use token with a 10-minute expiry.
8. `delivery_tokens` stores only a 64-character lowercase SHA-256 hex digest and no user ID.
9. The first consume of a token succeeds; replay, expiry, and concurrent consumption fail safely.
10. `POST /api/files` with a valid token stores the exact bytes on disk and inserts no uploader, filename, MIME type, or content hash.
11. A 5 MiB random upload downloads byte-identically; SHA-256 of the original and downloaded bytes match.
12. Uploads over 25 MiB and empty uploads return the correct error and leave no orphan file.
13. `GET /api/files/{fileId}` requires a JWT, streams the exact bytes, and returns `404` for a missing row or blob.
14. A successful download sets `last_downloaded_at`.
15. Path traversal and symlink escape attempts are rejected.
16. Only `POST /api/files` bypasses the bearer filter; every other file route is protected.
17. No server code parses or decrypts key material or file content.
18. No raw token, key material, or file bytes appear in logs.
19. `.\gradlew.bat clean test` passes, with the integration suite running against PostgreSQL.
20. The manual smoke flow from §10 succeeds.

---

## 12. Out of Scope

- One-time pre-key upload and atomic consumption.
- Sealed-sender message submission.
- Delivery tokens for messages.
- Automatic orphan-file deletion.
- Malware scanning, content moderation, image previews, thumbnails, and MIME detection.
- Client filename storage or `Content-Disposition` filenames.
- Range requests, `HEAD`, resumable uploads, and download acceleration.
- Per-file access control or conversation membership checks.
- File deduplication and content-addressable storage.
- Multi-device key bundles.
- Key rotation scheduling. Clients may re-upload a bundle whenever they rotate.
- Per-user or per-IP rate limiting for token minting and uploads.
- CORS headers.
- Server-side encryption, decryption, signature verification, or key parsing.
- Multi-part uploads.
- File deletion API.

---

## 13. Risks and Mitigations

| Risk                                                | Impact                                   | Mitigation                                                         |
|-----------------------------------------------------|------------------------------------------|--------------------------------------------------------------------|
| Stale `MVP.md` drives one-time pre-key work         | Wasted schema work and contract mismatch | Follow §2.1; schema is the source of truth                         |
| Key material is trimmed or decoded                  | Clients cannot use the bundle            | Store verbatim; exact-string tests                                 |
| Server verifies signatures                          | Violates blind-relay invariant           | No crypto imports; client verifies                                 |
| Upload route is accidentally public for all methods | Unauthenticated download of metadata     | Method-aware filter; test the full route matrix                    |
| Token replay                                        | Duplicate or unauthorized uploads        | Atomic `UPDATE ... RETURNING`; concurrency test                    |
| Token is logged in an error message                 | Upload credential leak                   | Never log raw tokens; generic errors                               |
| Oversized upload fills disk                         | DoS                                      | Early `Content-Length` check plus counting stream                  |
| Lying `Content-Length` bypasses the limit           | Disk exhaustion                          | Count actual bytes; abort at the cap                               |
| Temp file left on failure                           | Disk leak                                | `finally` cleanup; test failure paths                              |
| DB insert fails after file move                     | Orphan file                              | Delete final file; log cleanup failure                             |
| Process crash after move before insert              | Orphan file                              | Document manual cleanup; no automatic GC in this scope             |
| Path traversal through corrupted DB row             | Local file disclosure                    | Normalize, reject absolute/`..`, verify root, reject symlinks      |
| File ID enumeration                                 | Ciphertext disclosure                    | Keep file key in encrypted chat; document that IDs are not secrets |
| Upload token minting is unthrottled                 | Resource abuse                           | Short TTL; document rate limiting as a production blocker          |
| Orphan GC deletes a valid file                      | Data loss                                | Do not enable automatic file GC yet; manual SQL only               |
| File size limit diverges from schema                | Insert failures                          | Single constant `26_214_400`; schema check matches                 |
| Empty upload reaches the DB                         | Check constraint failure                 | Reject zero bytes before insert                                    |
| Download holds a DB connection                      | Connection pool exhaustion               | Close the DAO call before streaming                                |
| Key bundle fetch reveals soft-deleted users         | Privacy leak                             | Join `users` and require `deleted_at IS NULL`                      |

---

## 14. Implementation Order

1. **Stage 0** — Confirm schema, document contract decisions, update stale auth docs.
2. **Stage 1** — Key bundle model, DAO, validator, service, servlet, tests.
3. **Stage 2** — File attachment model, DAO, `FileUtil`, `FileService`, storage tests.
4. **Stage 3** — Delivery token DAO, hasher, service, mint endpoint, filter change, concurrency tests.
5. **Stage 4** — File upload/download servlet, wiring, end-to-end tests.
6. **Stage 5** — Hardening, token cleanup, security scan, logging review, documentation, acceptance run.

No stage starts until its predecessor’s gate passes.

---

## 15. Documentation Deliverables

After implementation:

- Update `docs/auth/README.md`:
  - narrow the “no delivery tokens” statement to “no sealed-sender message tokens”;
  - link to this feature document.
- Add `docs/key-bundle-and-file-attachments.md` with:
  - endpoint examples and status codes;
  - the client flow from §4.9;
  - the storage layout and size limit;
  - the token TTL and single-use rule;
  - the security invariants from §8;
  - the manual orphan cleanup SQL;
  - the known gaps: no rate limiting, no automatic GC, file IDs are enumerable.
- Keep `MVP.md` marked as outdated; do not silently rewrite historical plan documents.
