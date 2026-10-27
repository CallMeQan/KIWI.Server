# MVP.md — KIWI Server (Server-Side Only)

WARNING FOR AI AGENT: THIS FILE IS OUTDATED. ONLY FOR REFERENCE. TAKE schema.sql AS BASE FOR EVERYTHING

**Current-contract corrections (2026-10-27).** The sections below are historical.
Where they disagree, `schema.sql` and `docs/key-bundle-and-file-attachments-plan.md`
win:

- The database is PostgreSQL 18, not Oracle.
- Authentication is implemented and documented in `docs/auth/README.md`.
- `key_bundles` stores only `identity_key`, `signed_pre_key`, and
  `pre_key_signature`. There are no one-time pre-keys and no consume endpoint.
- Key bundle routes are `PUT /api/keys/bundle` and
  `GET /api/keys/bundle/{userId}`. `GET /api/keys/{userId}` is a temporary alias.
- `file_attachments` has no `uploader_id`. Uploads are authorized by a
  single-use delivery token from `POST /api/files/token`; the upload itself is
  `POST /api/files` with `Authorization: Delivery <token>`.
- `messages` has no `sender_id` and no `delivered` flag. Delivery state lives in
  `conversation_members.last_delivered_msg_id`.

## 1. What This Product Is

The KIWI server is a **blind relay and storage cabinet** for an end-to-end encrypted messaging app. It:

- Authenticates users and issues session tokens.
- Relays opaque ciphertext between clients (HTTP + WebSocket).
- Stores ciphertext messages for offline delivery.
- Stores ciphertext file blobs.
- Stores **public** pre-key bundles for session establishment.
- Relays encrypted group metadata and `SENDER_KEY_DIST` payloads without reading them.

The server **never** has access to plaintext, private keys, group names, member lists, or file content. This is the core invariant of the entire MVP.

---

## 2. Scope

### In scope (must ship)

- User register / login (JWT).
- Pre-key bundle upload / fetch / atomic one-time-key consumption.
- 1:1 conversation creation (idempotent).
- Group conversation creation, member add/remove, encrypted metadata update.
- Message send/receive over HTTP + WebSocket with offline storage.
- Encrypted file upload/download.
- Uniform JSON error responses.
- JUnit smoke test.

### Out of scope (explicitly not built)

- Server-side encryption/decryption of messages or files.
- `AESCryptoService` / `RSACryptoService` for user content.
- Server-side enforcement of group admin (owner-only) permissions — clients enforce.
- Sealed sender, post-quantum keys, push notifications, presence, typing indicators, calling.
- Encrypted DB columns (optional stretch, not required).

---

## 3. Tech Stack

| Layer | Choice |
|-------|--------|
| Language | Java 21 (Azul Zulu 21.54.107) |
| Build | **Gradle 8.10**, Groovy DSL |
| HTTP | **Jetty 12** (`ee10` Servlet environment, Jakarta Servlet 6) |
| WebSocket | Jetty 12 native WebSocket API (`jetty-websocket-jetty-server`) |
| JSON | Gson |
| DB | Oracle SQL via JDBC (`ojdbc11`) |
| DB access | `PreparedStatement`, hand-written DAO classes (no ORM) |
| Password hashing | BCrypt |
| Token | JWT |
| Logging | SLF4J |

**Jetty 12 package note:** Servlet classes come from `org.eclipse.jetty.ee10.*`; WebSocket from `org.eclipse.jetty.websocket.*`. Do **not** use Jetty 11 `org.eclipse.jetty.servlet.*`.

---

## 4. Architecture — MVC + OOP

The course requires **MVC** and **OOP**, so the design is layered accordingly.

### 4.1 MVC mapping (server-side)

| Layer | Contents | Responsibility |
|-------|----------|----------------|
| **Model** | `model/`, `dao/`, `service/` | Entities, persistence, business rules |
| **View** | `dto/`, `view/` | JSON DTOs and Model→DTO mapping. Controllers never serialize entities directly. |
| **Controller** | `http/`, `ws/` | Servlets and WebSocket handler. Parse request → call service → emit DTO. |

Flow: `Request → Controller → Service → DAO → DB`, then `Model → ViewMapper → DTO → JSON response`.

### 4.2 OOP obligations (must be visible in the code)

- **Encapsulation** — entity and DTO fields are `private` with getters/setters; `passwordHash` is never serialized to clients.
- **Inheritance** — `Conversation` → `DirectConversation` / `GroupConversation`; `GroupMember` → `GroupOwner`; a shared `BaseServlet` for all servlets; a shared `BaseDao` helper if useful.
- **Polymorphism** — `ConversationDao.findById` returns the correct subclass; services operate on `List<Conversation>` without `type` branches.
- **Abstraction** — every DAO and every service is an **interface** with an `…Impl` class. Controllers depend only on interfaces (also enables DI and tests).
- **Dependency inversion** — `Main` wires concrete impls into services/servlets via constructors.

### 4.3 Crypto classes — where they live

`CryptoService`, `AESCryptoService`, `RSACryptoService`, `SenderKey` are **client-side only** and are **not** implemented on the server. The server keeps only `KeyBundle` (a public-key store) and `FileAttachment` (ciphertext metadata). This is documented evidence that E2EE is preserved.

---

## 5. Domain Model (class inventory)

| Group | Class | Notes |
|-------|-------|-------|
| Identity | `User` | `userId`, `username`, `passwordHash`, `createdAt` |
| Identity | `Profile` | `userId`, `displayName`, `avatarBlobId` |
| Cryptography | `KeyBundle` | Public keys only: identity key, signed pre-key, signature, list of one-time pre-keys |
| Messaging | `Conversation` *(abstract)* | `conversationId`, `encryptedMeta`, `createdAt`, abstract `getType()` |
| Messaging | `DirectConversation` | extends `Conversation`, type `DIRECT` |
| Messaging | `GroupConversation` | extends `Conversation`, type `GROUP` |
| Messaging | `GroupMember` | `conversationId`, `userId`, `role`, `joinedAt` |
| Messaging | `GroupOwner` | extends `GroupMember`, role `OWNER` |
| Messaging | `Message` | `ciphertext`, `iv`, `messageType`, `clientMsgId`, `delivered` |
| Messaging | `FileAttachment` | `storagePath`, `ciphertextSize` — no file content |
| *(client-only)* | `CryptoService`, `AESCryptoService`, `RSACryptoService`, `SenderKey` | **Not implemented server-side** |

`messageType` values: `TEXT`, `FILE_KEY`, `SENDER_KEY_DIST`, `SYSTEM`.

---

## 6. Database Schema (Oracle)

File: `src/main/resources/schema.sql`. Applied manually before first run.

- `users` — `user_id`, `username` (unique), `password_hash`, `created_at`.
- `profiles` — FK to `users`, `display_name`, `avatar_blob_id`, `updated_at`.
- `key_bundles` — one row per user; `identity_key`, `signed_pre_key`, `pre_key_signature`, `one_time_pre_keys` (JSON array, stored as CLOB), `updated_at`.
- `conversations` — `conversation_id`, `type` (`DIRECT`/`GROUP`), `encrypted_meta` (nullable CLOB), `created_at`.
- `conversation_members` — PK (`conversation_id`, `user_id`), `role` (`MEMBER`/`OWNER`), `joined_at`.
- `messages` — `message_id`, `conversation_id`, `sender_id`, `ciphertext` (CLOB), `iv`, `message_type`, `client_msg_id`, `created_at`, `delivered` (0/1).
    - Indexes on `(conversation_id, message_id)` and `(conversation_id, delivered)`.
    - Unique index on `(conversation_id, sender_id, client_msg_id)` for dedup.
- `file_attachments` — `file_id`, `uploader_id`, `storage_path`, `ciphertext_size`, `created_at`.

Rule: every user-content column (`ciphertext`, `encrypted_meta`, `one_time_pre_keys`, file blobs on disk) is treated as an opaque string / opaque byte stream.

---

## 7. Configuration

Environment variables read once at boot; server fails fast if a required value is missing.

| Variable | Default | Required |
|----------|---------|----------|
| `KIWI_PORT` | `8080` | no |
| `KIWI_DB_URL` | local Oracle XEPDB1 | no |
| `KIWI_DB_USER` | `kiwi` | no |
| `KIWI_DB_PASSWORD` | — | yes |
| `KIWI_JWT_SECRET` | — | yes (≥32 bytes) |
| `KIWI_UPLOAD_DIR` | `./uploads` | no |
| `KIWI_TOKEN_TTL_MIN` | `1440` | no |

---

## 8. Persistence Layer (DAO)

One interface + one `…Impl` per entity. All queries use `PreparedStatement`. Every method opens a connection from a shared `Database` helper via try-with-resources.

| DAO | Key methods (signatures as spec) |
|-----|----------------------------------|
| `UserDao` | `insert`, `findByUsername`, `findById`, `existsByUsername` |
| `ProfileDao` | `upsert`, `findByUserId` |
| `KeyBundleDao` | `upsert`, `findByUserId`, `consumeOneTimePreKey(userId)` — **atomic**, in a transaction |
| `ConversationDao` | `insertDirect`, `insertGroup`, `findById` (returns polymorphic `Conversation`), `findByUser`, `findMemberIds`, `addMember`, `removeMember`, `isMember`, `updateEncryptedMeta` |
| `MessageDao` | `insert`, `findUndelivered`, `findHistory`, `markDelivered`, `existsByClientMsgId` |
| `FileAttachmentDao` | `insert`, `findById` |

**Atomic pre-key consumption:** `consumeOneTimePreKey` uses `SELECT … FOR UPDATE` on the user's row, removes one entry from the JSON array, updates, commits. Concurrent callers must never receive the same key.

---

## 9. Business Layer (Services)

One interface + one `…Impl` per service. Services are constructor-injected with the DAOs they need. Services never touch `ciphertext`/`iv`/file bytes except to pass them through.

| Service | Responsibility |
|---------|----------------|
| `AuthService` | Register (bcrypt hash, uniqueness check, create empty profile), login (bcrypt check, issue JWT), verify token |
| `KeyService` | Upload/replace bundle, fetch bundle, consume one pre-key |
| `ConversationService` | Create direct (idempotent), create group (caller becomes OWNER), list, add/remove member, update meta |
| `MessageService` | Send (membership check → dedup on `clientMsgId` → insert → push to online recipients via registry), fetch undelivered (marks delivered), fetch history |
| `FileService` | Upload ciphertext stream to disk + insert metadata row; look up attachment for download |

---

## 10. HTTP API (contracts only)

Base path `/api`. Every response: `{"success": bool, "message": string|null, "data": object|null}`.
All endpoints except `/api/auth/**` require `Authorization: Bearer <jwt>`.

### Auth
- `POST /api/auth/register` — body `{username, password}` → `201 {userId, username}`.
- `POST /api/auth/login` — body `{username, password}` → `200 {userId, token, expiresAt}`; `401` on bad creds.

### Key bundles
- `POST /api/keys/bundle` — body is the public `KeyBundle` → `200`.
- `GET /api/keys/bundle/{userId}` — returns the target bundle **without** consuming a pre-key.
- `POST /api/keys/consume/{userId}` — atomically claims one one-time pre-key → `{keyId, publicKey}`, or `404` if exhausted.

### Conversations
- `POST /api/conversations/direct` — body `{peerId}` → `ConversationResponse` (idempotent per pair).
- `POST /api/conversations/group` — body `{memberIds, encryptedMeta}` → `ConversationResponse`. Caller auto-added as OWNER.
- `GET /api/conversations` — list of `ConversationResponse` for the caller.
- `POST /api/conversations/{id}/members` — body `{userId}` → `200`. (Server does not enforce owner-only; clients do.)
- `DELETE /api/conversations/{id}/members/{userId}` → `200`.
- `PUT /api/conversations/{id}/meta` — body `{encryptedMeta}` → `200`.

### Messages
- `POST /api/messages` — body `{conversationId, ciphertext, iv, messageType, clientMsgId}` → `{messageId, createdAt}`. Persists, then pushes to online recipients. **Does not touch ciphertext.**
- `GET /api/messages/{conversationId}?since=&limit=` — if `since` absent, returns undelivered and marks delivered; otherwise returns history after `since`. Membership enforced.

### Files
- `POST /api/files` — `application/octet-stream` body (ciphertext) → `{fileId, size}`. Max 25 MB (`413` above).
- `GET /api/files/{fileId}` — streams ciphertext bytes. Any authenticated user may download (content is encrypted and the one-time key travels through the chat, not this endpoint).

### Error codes
`400` malformed · `401` unauthorized · `403` not a member · `404` not found · `409` conflict · `413` too large · `500` internal.

---

## 11. WebSocket Protocol

Endpoint: `ws://<host>:<port>/ws?token=<jwt>`. On connect, the token is verified; on failure, close with code `1008`.

### Envelope shape (both directions)

```
type:        "MESSAGE" | "ACK" | "ERROR" | "PING" | "PONG"
conversationId, messageId, senderId
ciphertext, iv, messageType, clientMsgId
createdAt, error
```

### Client → Server

- `PING` → server replies `PONG`.
- `MESSAGE` — same fields as the HTTP body, with `type: "MESSAGE"`. Server validates membership, persists via `MessageService.send`, forwards to each online recipient (excluding sender) as a `MESSAGE`, then returns `ACK` to sender with `messageId`.

### Server → Client

- `MESSAGE` — delivered ciphertext (identical strings to what sender submitted).
- `ACK` — `{messageId, clientMsgId}`.
- `ERROR` — `{error, clientMsgId?}`.

**Envelope invariant:** the WebSocket handler never parses, decodes, or validates `ciphertext` / `iv`. They are opaque strings.

---

## 12. Security Invariants (must hold and be cited in the report)

1. No class under `service/`, `http/`, `ws/`, or `dao/` imports `Cipher`, `MessageDigest`, or `Signature`. JWT HMAC signing in `JwtUtil` is the only allowed crypto exception.
2. `ChatWebSocket` passes `envelope.getCiphertext()` straight into `MessageService.send(...)` — no transform.
3. `MessageServlet` returns `MessageResponse.ciphertext` directly from the entity field.
4. `FileServiceImpl.upload` writes bytes with `Files.copy` — no decoding.
5. `KeyBundleDaoImpl.consumeOneTimePreKey` only removes an array entry; it never interprets key material.
6. Logs never contain passwords, tokens, ciphertext, IVs, or file content.

If any invariant is violated, E2EE is broken and the change must be reverted.

---

## 13. Project Layout

```
kiwi-server/
├── build.gradle, settings.gradle
├── README.md
├── src/main/resources/schema.sql
└── src/main/java/com/kiwi/server/
    ├── Main.java                  # boot Jetty 12, wire DAOs → services → controllers
    ├── config/                    # AppConfig, Database
    ├── exception/                 # ApiException, GlobalExceptionHandler
    ├── auth/                      # AuthService(+Impl), AuthFilter, JwtUtil
    ├── model/                     # entities (§5)
    ├── dao/                       # interface + Impl per entity
    ├── service/                   # interface + Impl per domain
    ├── dto/                       # request/response POJOs + ApiResponse + WsEnvelope
    ├── view/                      # ViewMapper (Model→DTO), JsonUtil (Gson config)
    ├── http/                      # BaseServlet + one servlet per resource
    ├── ws/                        # WsServlet, ChatWebSocket, WsSessionRegistry
    └── util/                      # HttpUtil, FileUtil
```

`Main` is the only place that instantiates concrete impls (composition root).

---

## 14. Milestones (build in this order; each must compile + pass a smoke test)

1. **Skeleton** — Gradle project, Jetty 12 boots, `/api/health` returns `{status:"ok"}`. `AppConfig`, `Database`, `BaseServlet`, `ApiResponse`, `JsonUtil`.
2. **Auth** — `User`/`Profile` models and DAOs, `AuthService`, `AuthServlet`, `AuthFilter`, `JwtUtil`. Register + login working.
3. **Key bundles** — `KeyBundle`, DAO with atomic `consumeOneTimePreKey`, service, servlet, three endpoints. Concurrent-consume test passes.
4. **Conversations** — `Conversation` hierarchy, DAOs, service, servlet. `findById` returns the correct subclass (assert with `instanceof` — OOP evidence). Idempotent direct-create.
5. **Messages + WebSocket** — `Message`, DAO, service, servlet. `WsServlet`, `ChatWebSocket`, `WsSessionRegistry`, `WsEnvelope`. Online + offline delivery both work. Idempotency on `clientMsgId`.
6. **Files** — `FileAttachment`, DAO, service, servlet. Byte-identical round-trip test.
7. **Polish** — uniform error responses, CORS filter if a browser client is used, `README.md`, JUnit smoke test.

---

## 15. Acceptance Criteria

The MVP is done when:

1. Server starts with valid config and logs its port.
2. Register → login returns a valid JWT.
3. Two `POST /api/keys/consume/{id}` calls return **different** pre-keys; a third returns `404`.
4. `POST /api/conversations/direct` called twice with the same peer returns the same `conversationId`.
5. Group create with 3 members → each member's `GET /api/conversations` returns the conversation with `encryptedMeta` byte-for-byte unchanged.
6. A sends 100 messages over HTTP while B is offline → B's first `GET /api/messages/{convId}` returns all 100; second call returns none.
7. Two WS clients in one conversation: A sends `MESSAGE` → B receives identical `ciphertext`/`iv` → A receives `ACK`.
8. `POST /api/files` with 5 MB of random bytes → on-disk file is byte-identical; DB row has only `storage_path` and `ciphertext_size`.
9. Every ciphertext column is written/read verbatim (no trim, no Base64 decode).
10. Grep for `Cipher.getInstance` / `.doFinal(` under `service/`, `http/`, `ws/`, `dao/` returns zero matches.

---

## 16. README Deliverable

Must contain:

- **Prerequisites** — Java 21, Gradle 8.10+, Oracle XE 21c/XEPDB1.
- **DB setup** — `sqlplus` commands to create the `kiwi` user and run `schema.sql`.
- **Environment** — table of `KIWI_*` variables with examples.
- **Run** — `./gradlew build` then `./gradlew run`.
- **Test** — `./gradlew test` (JUnit smoke test).
- **Architecture note** — one paragraph covering: blind-relay model, MVC mapping (Model = `model/dao/service`, View = `dto/view`, Controller = `http/ws`), and OOP evidence (Conversation hierarchy, DAO/Service interfaces, dependency inversion via `Main`).
- **Course report pointer** — reference §4 (OOP/MVC) and §12 (security invariants) of this file as submission evidence.
