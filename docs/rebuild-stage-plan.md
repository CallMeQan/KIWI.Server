# KIWI Server — Stage-by-Stage Rebuild Plan

**Date:** 2026-10-24  
**Status:** Approved direction. MVP.md is the fixed contract. Existing foundation is replaced, not patched.  
**Scope:** Server-side MVP only. E2EE invariant is non-negotiable.

WARNING FOR AI AGENT: THIS FILE IS OUTDATED, ONLY FOR REFERENCE. TAKE schema.sql as BASE for EVERYTHING

---

## 1. Decision Summary

The repository currently contains a small Jetty prototype, not the product described by `MVP.md`. It differs in routing model, persistence, authentication, packaging, and build tooling. Patching it would cost more than replacing it and would leave mixed conventions in the submission.

Decision:

1. `MVP.md` wins every conflict.
2. Delete the existing `com.callmeqan` implementation.
3. Rebuild under `com.kiwi.server` with the layout in `MVP.md` §13.
4. Use Gradle 8.10 with Groovy DSL, Jetty 12 `ee10` Servlet environment, Oracle JDBC, Gson, BCrypt, JJWT, and JUnit 5.
5. Keep the server a blind relay. No server-side content crypto.
6. Build in seven milestones. Each milestone must compile, pass its gate, and preserve the security invariants before the next starts.

The old code is useful only as a reference for Jetty 12. It is not part of the target architecture.

---

## 2. Repository Audit

### 2.1 Current state

- Build: `build.gradle.kts`, Kotlin DSL. Gradle wrapper is 9.6.0. Java toolchain is 21.
- HTTP: Jetty 12 core `Handler` API. No Jakarta Servlet usage.
- Routing: `PathMappingsHandler` and custom `ApiHandler` subclasses.
- WebSocket: a single echo endpoint built on `Session.Listener.AbstractAutoDemanding`.
- Persistence: `InMemoryUserRepository`. No JDBC, no Oracle, no `schema.sql`.
- Auth: in-memory opaque random tokens with a `ConcurrentHashMap` session table. No JWT.
- Password hashing: PBKDF2 implementation, currently deleted in the working tree.
- Crypto: `CryptoManager` with AES/RSA content encryption, currently deleted in the working tree. This class must not exist on the server.
- Packages: `com.callmeqan.*`. DTOs are Java records. No `model`/`dao`/`service` separation.
- Tests: none. `src/test/java` and `src/test/resources` exist but are empty.
- Docs: no `README.md`, no `docs/`.
- Working tree: `MVP.md` is untracked; three source changes are uncommitted. `./gradlew compileJava` fails because `AuthService` still calls the deleted `PasswordHasher` and `CryptoManager`.

### 2.2 What can be reused

- Jetty 12 dependency version `12.0.40` is current and works.
- Java 21 toolchain setting.
- Gson dependency and `Instant` adapter idea.
- `ApiException` hierarchy idea, though it must be extended and moved.
- General servlet-free handler knowledge is not reused because the target is `ee10` Servlet.

### 2.3 What must be removed

- All of `src/main/java/com/callmeqan`.
- `build.gradle.kts` and `settings.gradle.kts`.
- Any in-memory repository or session-table auth.
- Any server-side AES/RSA code and any validation that imports `Cipher`, `Signature`, or `MessageDigest` outside JWT.
- Echo WebSocket behavior.
- Record-based entities and DTOs for the domain model. The course requires private fields with getters/setters.

---

## 3. Contract Gaps Found in MVP.md

These are places where the contract is ambiguous or internally inconsistent. The resolution below is binding for this rebuild. None of these changes the blind-relay invariant.

### 3.1 Single `delivered` flag cannot represent group offline delivery

`messages.delivered` is one flag per message, but a group message has several recipients. If the first member fetches an undelivered message and the server sets `delivered = 1`, every other member loses it.

Resolution:

- Add `conversation_members.last_delivered_message_id` to the schema.
- Undelivered fetch means: messages in the conversation with `message_id > last_delivered_message_id` for the calling member, excluding messages sent by that member.
- The fetch advances the caller's cursor to the highest returned message ID.
- `messages.delivered` remains in the schema for compatibility and is set to `1` when a message is fetched by any member. It is an audit flag only. Queries use the member cursor.
- This is the smallest change that satisfies acceptance criterion 6 and works for groups.

If the course submission forbids any schema addition, the fallback is global `delivered` semantics. That fallback is known to be wrong for groups and should be documented as a limitation. The recommended path is the member cursor.

### 3.2 Direct conversation idempotency has no uniqueness constraint

`conversations` has no pair key. Two concurrent `POST /api/conversations/direct` calls for the same pair could create duplicates.

Resolution:

- Keep the schema unchanged for this problem.
- In one transaction, lock both user rows in ascending ID order with `SELECT user_id FROM users WHERE user_id IN (?, ?) ORDER BY user_id FOR UPDATE`.
- Search for an existing `DIRECT` conversation whose member set is exactly those two users.
- Insert only when absent.
- The user-row locks serialize all direct creation for that pair and avoid deadlocks.

### 3.3 Every response envelope versus the health example

MVP.md §10 says every response uses `{"success", "message", "data"}`. Milestone 1 shows `/api/health` returning `{status:"ok"}`.

Resolution: health returns the standard envelope with `data: {"status":"ok"}`. The health endpoint is public. Every product endpoint except `/api/auth/**` requires a JWT.

### 3.4 Register response

MVP.md §10 defines register as `201 {userId, username}` and login as the token-issuing call. The old prototype issued a token on register.

Resolution: follow the contract. Register does not return a token. The acceptance flow is register, then login.

### 3.5 Error codes are HTTP statuses, not envelope fields

The envelope has no `code` field. MVP.md §10 lists HTTP error codes.

Resolution:

- Keep an internal `errorCode` on `ApiException` for logs and tests.
- Serialize only `success`, `message`, and `data`.
- HTTP status carries the category.
- `data` is `null` on errors.

### 3.6 Conversation response shape is not defined

Resolution: `ConversationResponse` contains:

- `conversationId`
- `type` (`DIRECT` or `GROUP`)
- `encryptedMeta` (opaque, byte-for-byte)
- `createdAt`
- `memberIds`
- `myRole`

This gives clients enough routing information without exposing plaintext. Group names and member display data remain inside `encryptedMeta` on the client.

### 3.7 `since` and `limit` are not typed

Resolution:

- `since` is the last seen numeric `messageId`, exclusive.
- `limit` is an integer, default 100, maximum 500.
- Without `since`, the endpoint returns undelivered messages for the caller and advances the member cursor.
- With `since`, it returns history after that message ID and also advances the cursor to the highest returned ID.
- Messages sent by the caller are not returned as undelivered. They may appear in history.

### 3.8 File identifiers and paths

Resolution:

- `fileId` is a database identity value.
- The server generates the on-disk name. Client filenames are never used in paths.
- `storage_path` stores a relative path below `KIWI_UPLOAD_DIR`.
- Downloads are allowed for any authenticated user, per contract.
- The one-time file key travels in the encrypted chat, never through the file endpoint.

### 3.9 WebSocket authentication transport

The contract puts the JWT in the query string. This is required for browser clients that cannot set headers during the upgrade.

Resolution:

- Accept `?token=<jwt>` only.
- Never log the query string or token.
- Invalid or missing token closes with `1008`.
- The token is verified before the session is registered.

### 3.10 CORS

MVP.md says CORS is optional. Resolution: include a small `CorsFilter` gated by `KIWI_CORS_ORIGIN`. Default is unset, which disables CORS. Setting it to a concrete origin enables preflight and response headers. Do not default to `*`.

---

## 4. Global Technical Decisions

### 4.1 Build and runtime

| Item | Decision |
|---|---|
| Java | 21 |
| Gradle | 8.10, Groovy DSL |
| HTTP | Jetty 12.0.40 `ee10` Servlet, Jakarta Servlet 6 |
| WebSocket | Jetty native API through `jetty-ee10-websocket-jetty-server` 12.0.40 |
| JSON | Gson 2.10.1, `serializeNulls`, `Instant` adapter |
| DB | Oracle JDBC `ojdbc11` 23.5.0.24.07 |
| DB access | `PreparedStatement`, hand-written DAOs, no ORM |
| Password | `jbcrypt` 0.4, cost 12 |
| JWT | `jjwt` 0.12.5, HS256 |
| Logging | SLF4J API with Logback console backend |
| Tests | JUnit 5.10.2 |

The Gradle wrapper must be changed to 8.10 to match the contract. The wrapper jar can download 8.10 without replacement; only `gradle-wrapper.properties` changes.

### 4.2 Package and layering

```
com.kiwi.server
├── Main
├── config/        AppConfig, Database
├── exception/     ApiException hierarchy, GlobalExceptionHandler
├── auth/          AuthService, AuthServiceImpl, AuthFilter, JwtUtil
├── model/         entities
├── dao/           interfaces + Impl
├── service/       interfaces + Impl
├── dto/           request/response + ApiResponse + WsEnvelope
├── view/          ViewMapper, JsonUtil
├── http/          BaseServlet + one servlet per resource
├── ws/            WsServlet, ChatWebSocket, WsSessionRegistry
└── util/          HttpUtil, FileUtil
```

Controllers depend on service interfaces. Services depend on DAO interfaces. `Main` is the only composition root. No static service locator.

### 4.3 OOP evidence

- Encapsulation: all entity and DTO fields private with getters/setters. No public fields. Password hash never leaves the model layer.
- Inheritance: `Conversation` → `DirectConversation` / `GroupConversation`; `GroupMember` → `GroupOwner`; `BaseServlet`; `BaseDao`.
- Polymorphism: `ConversationDao.findById` returns `Conversation` subclasses; services use `List<Conversation>` with no `type` switch.
- Abstraction: every DAO and service is an interface plus `…Impl`.
- Dependency inversion: constructors accept interfaces; `Main` supplies implementations.

### 4.4 Entity and DTO style

Use classic POJOs, not records, for anything the course inspects for encapsulation. Records are allowed only for private internal value holders if they do not weaken the OOP evidence. Default to POJOs.

### 4.5 Identifiers and timestamps

- All surrogate keys are `NUMBER(19) GENERATED BY DEFAULT AS IDENTITY`.
- Java type is `long`.
- API IDs are JSON numbers.
- Timestamps are `TIMESTAMP WITH TIME ZONE` in Oracle and `Instant` in Java.
- JSON timestamps are ISO-8601 UTC strings.
- Usernames preserve the submitted case but are unique case-insensitively via `UPPER(username)`.

### 4.6 Transactions

`Database` provides:

- `withConnection(SqlWork<T>)` — opens a connection or reuses the transaction-bound connection.
- `inTransaction(SqlWork<T>)` — sets auto-commit false, commits, rolls back on any exception, restores auto-commit.
- A `ThreadLocal<Connection>` carries the transaction connection to DAOs without changing DAO signatures.

Rules:

- One DAO method may own a transaction when the operation is atomic within one table: pre-key consumption.
- A service owns the transaction when several DAO calls must commit together: register, direct create, group create.
- Any exception triggers rollback. Never swallow a rollback failure.
- No connection is held across an HTTP response write.

### 4.7 CLOB handling

- Ciphertext, encrypted metadata, and one-time pre-key JSON use CLOB.
- Writes use a character stream, not string concatenation.
- Reads use `ResultSet.getString`, which is safe for CLOB in Oracle JDBC.
- No trimming, Base64 decoding, normalization, or newline rewriting of any user-content column.
- Empty string and `null` are distinguished where the contract allows null.

### 4.8 Error model

- `ApiException` subclasses: validation 400, unauthorized 401, forbidden 403, not found 404, conflict 409, payload too large 413, internal 500.
- `GlobalExceptionHandler` writes the envelope and never leaks stack traces.
- `BaseServlet` catches `ApiException`, `JsonParseException`, and unexpected exceptions.
- Unknown routes hit `NotFoundServlet` and return the envelope with 404.
- 405 responses set `Allow`.
- Logs contain method, path, status, and exception class. Never tokens, passwords, ciphertext, IVs, or file bytes.

### 4.9 Security invariants enforcement

- A source-scanning JUnit test fails if `service/`, `http/`, `ws/`, or `dao/` imports `javax.crypto.Cipher`, `java.security.Signature`, or `MessageDigest`.
- The only allowed crypto import is JWT HMAC inside `auth/JwtUtil`.
- `ChatWebSocket` forwards `ciphertext` and `iv` without transformation.
- `MessageServlet` returns entity fields directly.
- `FileServiceImpl.upload` uses `Files.copy` or a byte-buffer loop. No decode.
- `KeyBundleDaoImpl.consumeOneTimePreKey` parses the JSON array only to remove one object. It never inspects key contents.
- Logging review is part of milestone 7.

---

## 5. Target Schema

File: `src/main/resources/schema.sql`. Applied manually before first run.

### 5.1 Tables

- `users`
  - `user_id NUMBER(19) IDENTITY PRIMARY KEY`
  - `username VARCHAR2(32) NOT NULL`
  - `password_hash VARCHAR2(100) NOT NULL`
  - `created_at TIMESTAMP WITH TIME ZONE NOT NULL`
  - unique function-based index on `UPPER(username)`
- `profiles`
  - `user_id` PK and FK to `users` with cascade delete
  - `display_name VARCHAR2(100) NULL`
  - `avatar_blob_id NUMBER(19) NULL`
  - `updated_at TIMESTAMP WITH TIME ZONE NOT NULL`
- `key_bundles`
  - `user_id` PK and FK to `users` with cascade delete
  - `identity_key VARCHAR2(4000) NOT NULL`
  - `signed_pre_key VARCHAR2(4000) NOT NULL`
  - `pre_key_signature VARCHAR2(1000) NOT NULL`
  - `one_time_pre_keys CLOB NOT NULL`
  - `updated_at TIMESTAMP WITH TIME ZONE NOT NULL`
- `conversations`
  - `conversation_id NUMBER(19) IDENTITY PRIMARY KEY`
  - `type VARCHAR2(10) NOT NULL CHECK (type IN ('DIRECT','GROUP'))`
  - `encrypted_meta CLOB NULL`
  - `created_at TIMESTAMP WITH TIME ZONE NOT NULL`
- `conversation_members`
  - `conversation_id`, `user_id`, composite PK
  - `role VARCHAR2(10) NOT NULL CHECK (role IN ('MEMBER','OWNER'))`
  - `joined_at TIMESTAMP WITH TIME ZONE NOT NULL`
  - `last_delivered_message_id NUMBER(19) NULL` — delivery cursor extension
  - FKs to `conversations` and `users`
- `messages`
  - `message_id NUMBER(19) IDENTITY PRIMARY KEY`
  - `conversation_id`, `sender_id` FKs
  - `ciphertext CLOB NOT NULL`
  - `iv VARCHAR2(256) NULL`
  - `message_type VARCHAR2(20) NOT NULL CHECK (...)`
  - `client_msg_id VARCHAR2(64) NOT NULL`
  - `created_at TIMESTAMP WITH TIME ZONE NOT NULL`
  - `delivered NUMBER(1) DEFAULT 0 NOT NULL CHECK (delivered IN (0,1))`
- `file_attachments`
  - `file_id NUMBER(19) IDENTITY PRIMARY KEY`
  - `uploader_id` FK to `users`
  - `storage_path VARCHAR2(512) NOT NULL`
  - `ciphertext_size NUMBER(19) NOT NULL`
  - `created_at TIMESTAMP WITH TIME ZONE NOT NULL`

### 5.2 Indexes

- `uq_users_username_ci` unique on `UPPER(username)`.
- `idx_profiles_avatar` on `profiles(avatar_blob_id)`.
- `idx_members_user` on `conversation_members(user_id)`.
- `idx_messages_conv_msg` on `messages(conversation_id, message_id)`.
- `idx_messages_conv_delivered` on `messages(conversation_id, delivered)`.
- `uq_messages_client` unique on `(conversation_id, sender_id, client_msg_id)`.
- `uq_files_path` unique on `file_attachments(storage_path)`.

### 5.3 Schema notes

- No foreign key from `profiles.avatar_blob_id` at table creation time because `file_attachments` is created later. Add it with `ALTER TABLE` after `file_attachments`, using `ON DELETE SET NULL`, or leave it application-enforced. The rebuild uses the `ALTER TABLE` FK.
- `conversation_members.last_delivered_message_id` has no FK to `messages` to avoid a circular dependency and to keep old message IDs valid after cleanup. It is application-enforced.
- `key_bundles.one_time_pre_keys` is an opaque JSON array. The server validates only that it is a JSON array of objects with `keyId` and `publicKey`.
- `VARCHAR2(4000)` is the safe non-extended Oracle limit for public keys. If a client needs larger key material, the column must become CLOB in a later revision.

---

## 6. Stage-by-Stage Plan

Each stage has a goal, concrete deliverables, design decisions, and a gate. Do not start the next stage until the gate passes.

---

### Stage 0 — Remove the prototype

**Goal:** Start from a clean target tree.

**Work:**

- Delete `src/main/java/com/callmeqan`.
- Delete `build.gradle.kts` and `settings.gradle.kts`.
- Delete empty or stale test artifacts.
- Keep `MVP.md`, `.gitignore`, Gradle wrapper files, and `docs/`.
- Commit the deletion separately so the rebuild diff is readable.

**Gate:** `git status` shows only intentional changes. No `com.callmeqan` references remain outside historical commits.

---

### Stage 1 — Skeleton

**Goal:** A Jetty 12 `ee10` server boots, fails fast on bad config, and answers health and not-found requests with the standard envelope.

**Deliverables:**

- `build.gradle`, `settings.gradle`, wrapper pinned to Gradle 8.10.
- `src/main/resources/schema.sql` with the full target schema.
- `config/AppConfig.java` — env parsing, defaults, required checks, secret length check.
- `config/Database.java` — driver load, `withConnection`, `inTransaction`, thread-local transaction connection.
- `exception/ApiException.java` and subclasses.
- `exception/GlobalExceptionHandler.java`.
- `dto/ApiResponse.java`.
- `dto/HealthData.java`.
- `view/JsonUtil.java`.
- `http/BaseServlet.java`.
- `http/HealthServlet.java`.
- `http/NotFoundServlet.java`.
- `Main.java` — composition root, Jetty boot, shutdown.
- `src/test/java/com/kiwi/server/HealthSmokeTest.java`.

**Design decisions:**

- `Main` binds `0.0.0.0` by default through Jetty’s `Server(port)`.
- Missing `KIWI_DB_PASSWORD` or `KIWI_JWT_SECRET` aborts boot with a single clear error.
- JWT secret must be at least 32 UTF-8 bytes.
- `Database` does not open a connection at boot. It loads the driver and validates config. This lets health checks pass while Oracle is down, and avoids startup coupling.
- `KIWI_UPLOAD_DIR` is created at boot. Failure aborts boot.
- Health is public. All future product endpoints are protected by `AuthFilter`.
- Unknown routes return the envelope, not Jetty’s HTML error page.
- `JsonUtil` serializes nulls so `message` and `data` are always present.
- `ApiResponse` is a POJO, not a record.

**Tests and gate:**

- `gradlew.bat clean build` passes on Gradle 8.10.
- Start with valid env. `GET /api/health` returns `200` and `{"success":true,"message":null,"data":{"status":"ok"}}`.
- `GET /api/unknown` returns `404` with the envelope.
- Start with a missing secret. Process exits non-zero and logs which variable is missing.
- The automated smoke test starts the server on port 0 and asserts health and 404.

---

### Stage 2 — Authentication

**Goal:** Register, login, JWT issuance, and JWT enforcement.

**Deliverables:**

- `model/User.java`, `model/Profile.java`.
- `dao/UserDao.java`, `dao/UserDaoImpl.java`, `dao/ProfileDao.java`, `dao/ProfileDaoImpl.java`.
- `auth/JwtUtil.java` — HS256, subject user ID, username claim, issued-at, expiration.
- `auth/AuthService.java`, `auth/AuthServiceImpl.java`.
- `auth/AuthFilter.java`.
- `http/AuthServlet.java`.
- `dto/RegisterRequest.java`, `dto/LoginRequest.java`, `dto/RegisterResponse.java`, `dto/LoginResponse.java`.
- `view/ViewMapper.java` for user/profile mapping.
- `util/HttpUtil.java` for bearer extraction and JSON body reading.
- `exception/ForbiddenException.java` if not already present.

**API:**

- `POST /api/auth/register` `{username, password}` → `201 {userId, username}`.
- `POST /api/auth/login` `{username, password}` → `200 {userId, token, expiresAt}`.
- `GET /api/auth/me` is a useful addition for smoke tests; it returns the current profile. Mark it as an implementation aid, not a contract requirement.
- Wrong credentials return `401` with the same message for unknown user and bad password.

**Design decisions:**

- Usernames: trim, reject empty, 3–32 characters, allowed `A-Z a-z 0-9 _ - .`.
- Case-insensitive uniqueness and lookup. Store the original case for display.
- Password: 8–128 characters. BCrypt cost 12. Never log or serialize the hash.
- Register is one transaction: insert user, insert empty profile. If either fails, roll back.
- JWT TTL from `KIWI_TOKEN_TTL_MIN`, default 1440 minutes.
- JWT claims: `sub` = user ID, `username`, `iat`, `exp`. No roles, no group claims. Authorization is checked per request against the DB.
- `AuthFilter` maps `/api/*`, skips `/api/auth/*`, `/api/health`, and `OPTIONS`. It verifies the token, loads the user, and stores `authUserId` and `authUsername` as request attributes.
- Token verification failures return `401` with `WWW-Authenticate: Bearer`.
- There is no server-side session table. Logout is client-side token discard. Revocation is out of scope.
- Password reset, email verification, and login rate limiting are out of scope for the MVP.

**Tests and gate:**

- Register returns 201 and no token.
- Duplicate username, including different case, returns 409.
- Login returns a token that `GET /api/auth/me` accepts.
- Bad password returns 401.
- Missing or malformed token on a protected route returns 401.
- Expired token returns 401. Unit-test this with a short TTL.
- Tampered token returns 401.
- The DB integration path is tested when `KIWI_TEST_DB_*` is set; otherwise tests that need Oracle are skipped with a clear assumption message.

---

### Stage 3 — Pre-key bundles

**Goal:** Public key storage and atomic one-time pre-key consumption.

**Deliverables:**

- `model/KeyBundle.java`, `model/OneTimePreKey.java`.
- `dao/KeyBundleDao.java`, `dao/KeyBundleDaoImpl.java`.
- `service/KeyService.java`, `service/KeyServiceImpl.java`.
- `http/KeyServlet.java`.
- `dto/KeyBundleRequest.java`, `dto/KeyBundleResponse.java`, `dto/ConsumedPreKeyResponse.java`.

**API:**

- `POST /api/keys/bundle` — replace the caller’s bundle. Body contains public keys only.
- `GET /api/keys/bundle/{userId}` — return the bundle without consuming a key.
- `POST /api/keys/consume/{userId}` — atomically remove and return one one-time pre-key.
- Exhausted list returns `404`.

**Design decisions:**

- One bundle row per user. Upload is a full replace, not a merge.
- Identity key, signed pre-key, and signature are opaque strings. Validate non-blank and length only.
- `one_time_pre_keys` is a CLOB JSON array. The DAO parses it with Gson as a `JsonArray`, removes the first element, writes it back, and commits. It never interprets or validates key material beyond `keyId`/`publicKey` structure.
- Consumption uses `SELECT ... FOR UPDATE` on the `key_bundles` row. Concurrent callers serialize on the row lock. No two callers receive the same key.
- The transaction is owned by the DAO method because the operation is atomic within one row.
- Returned shape: `{keyId, publicKey}`.
- Upload replaces the list. If a client re-uploads a list containing already-consumed keys, that is the client’s error. The server does not remember consumed key IDs.
- A user may fetch their own bundle. There is no ownership restriction on fetch or consume; the initiator needs the target’s public bundle.
- Bundle fetch must not mutate the row.

**Tests and gate:**

- Upload, fetch, and confirm the returned strings are identical.
- Consume twice and confirm different `keyId` values.
- Exhaust the list and confirm the next consume returns 404.
- Concurrency test: 16 threads consume from a bundle with 16 keys. All succeed with distinct keys. A 17th returns 404.
- Concurrent consume of a one-key bundle: exactly one success, one 404.
- No `Cipher`, `Signature`, or `MessageDigest` import in the DAO or service.

---

### Stage 4 — Conversations

**Goal:** Direct and group conversation lifecycle, membership, and opaque metadata.

**Deliverables:**

- `model/Conversation.java` (abstract), `DirectConversation.java`, `GroupConversation.java`.
- `model/GroupMember.java`, `model/GroupOwner.java`.
- `dao/ConversationDao.java`, `dao/ConversationDaoImpl.java`.
- `service/ConversationService.java`, `service/ConversationServiceImpl.java`.
- `http/ConversationServlet.java`.
- `dto/DirectConversationRequest.java`, `dto/GroupConversationRequest.java`, `dto/ConversationResponse.java`, `dto/MemberRequest.java`, `dto/UpdateMetaRequest.java`.

**API:**

- `POST /api/conversations/direct` `{peerId}` → `ConversationResponse`, idempotent.
- `POST /api/conversations/group` `{memberIds, encryptedMeta}` → `ConversationResponse`.
- `GET /api/conversations` → list for the caller.
- `POST /api/conversations/{id}/members` `{userId}` → 200.
- `DELETE /api/conversations/{id}/members/{userId}` → 200.
- `PUT /api/conversations/{id}/meta` `{encryptedMeta}` → 200.

**Design decisions:**

- Direct creation:
  - Reject self-conversation and unknown peer.
  - Lock both user rows in ascending ID order.
  - Look for an existing direct conversation with exactly those two members.
  - Create if absent, add both members, commit.
  - Return the same ID on repeated calls and under concurrency.
- Group creation:
  - Caller is always added as `GroupOwner`, even if present in `memberIds`.
  - Duplicate member IDs are deduplicated.
  - All members must exist; otherwise 404 and rollback.
  - `encryptedMeta` is stored verbatim as CLOB. Null is allowed but clients should send it.
  - One transaction for conversation plus all memberships.
- `ConversationDao.findById` reads `type` and returns `DirectConversation` or `GroupConversation`. Services and controllers must not branch on `type`.
- `ConversationResponse` includes `memberIds` and `myRole`. For direct conversations, the other member is derivable from the caller.
- Membership rules:
  - Any member can read the conversation.
  - Any member can add, remove, and update metadata. The server does not enforce owner-only, per contract. Clients enforce it.
  - Non-members receive 403.
  - Adding an existing member is idempotent and returns 200.
  - Removing a non-member is idempotent and returns 200.
  - A member may remove themselves. This is how a client leaves a group.
- The server does not enforce “last owner” protection. That is a client rule for this MVP. Note it in the report and README.
- Group listing returns only conversations where the caller is a member.
- Metadata updates overwrite the CLOB. No merge, no parse, no trim.
- Do not expose `senderId` lists or decrypted group data.

**Tests and gate:**

- `POST /direct` twice returns the same ID.
- Concurrent `POST /direct` from both peers returns one ID, and only one conversation row exists.
- Group with three members: each member sees it in their list, and `encryptedMeta` is byte-for-byte identical to upload.
- `ConversationDao.findById` returns `DirectConversation` for a direct row and `GroupConversation` for a group row; assert with `instanceof`.
- Creator role is `OWNER`; other members are `MEMBER`.
- Non-member add/remove/meta returns 403.
- Duplicate member add returns 200.
- Unknown peer/member returns 404.

---

### Stage 5 — Messages and WebSocket

**Goal:** Durable ciphertext relay over HTTP and WebSocket, with deduplication and offline delivery.

**Deliverables:**

- `model/Message.java`.
- `dao/MessageDao.java`, `dao/MessageDaoImpl.java`.
- `service/MessageService.java`, `service/MessageServiceImpl.java`, `service/SendResult.java`.
- `http/MessageServlet.java`.
- `ws/WsServlet.java`, `ws/ChatWebSocket.java`, `ws/WsSessionRegistry.java`.
- `dto/SendMessageRequest.java`, `dto/MessageResponse.java`, `dto/WsEnvelope.java`, `dto/AckPayload.java`.
- `util/HttpUtil.java` additions for query-int parsing.

**API:**

- `POST /api/messages` `{conversationId, ciphertext, iv, messageType, clientMsgId}` → `{messageId, createdAt}`.
- `GET /api/messages/{conversationId}?since=&limit=` → list of `MessageResponse`.
- Without `since`: undelivered for the caller.
- With `since`: history after the ID.

**Design decisions:**

- `MessageService.send` is the single write path for HTTP and WebSocket.
- It checks membership, checks `clientMsgId` dedup, inserts, and returns `SendResult` with the message and a duplicate flag.
- Dedup is protected by the unique index `(conversation_id, sender_id, client_msg_id)`. On a constraint violation, re-read the existing row and return it instead of failing. Two concurrent identical sends produce one row and two successful ACKs.
- A duplicate send does not re-push to online recipients. It only ACKs the sender with the original message ID.
- `ciphertext` and `iv` are opaque. The service never parses, decodes, or validates them beyond non-null/length limits.
- Message types: `TEXT`, `FILE_KEY`, `SENDER_KEY_DIST`, `SYSTEM`. Reject anything else with 400.
- `iv` may be null for message types that do not use one. Store null as null.
- Offline delivery uses `conversation_members.last_delivered_message_id`. A fetch advances the caller’s cursor to the highest returned message ID in the same transaction as the read.
- `messages.delivered` is set to 1 for rows returned by any fetch. It is an audit flag.
- Push after commit. If the push fails, the message is still durable and the recipient can fetch it.
- Online registry: `ConcurrentHashMap<Long, Set<Session>>`. One user may have several sessions. Remove empty sets on close.
- ACK is sent to the sender after the DB commit. It contains `messageId` and `clientMsgId`.
- WebSocket error envelope contains `error` and, when known, `clientMsgId`.
- Ping/pong is application-level. `PING` gets `PONG`. Jetty’s protocol-level ping is not exposed to the app.

**WebSocket wiring:**

- Use `JettyWebSocketServletContainerInitializer.configure(context, (servletContext, container) -> container.addMapping("/ws", ...))` from `org.eclipse.jetty.ee10.websocket.server.config`.
- `WsServlet` is mapped to `/ws` and returns `426 Upgrade Required` for a plain HTTP GET. The initializer’s upgrade filter handles genuine upgrades before the servlet.
- The `WebSocketCreator` reads the `token` query parameter, verifies it, and returns `null` or closes with 1008 on failure. A rejected creator must not create a session.
- `ChatWebSocket` extends `Session.Listener.AutoDemanding`.
- On open: register session under the authenticated user.
- On text: parse `WsEnvelope`; handle only `PING` and `MESSAGE`; unknown types get `ERROR`.
- On close/error: unregister.
- On send failure: log status without ciphertext or token; remove dead session.

**Tests and gate:**

- A sends 100 messages while B is offline. B’s first fetch returns all 100 in order; the second returns none. This is acceptance 6.
- A and B both online over WebSocket: A sends `MESSAGE`; B receives identical `ciphertext` and `iv`; A receives `ACK` with the same `messageId` and `clientMsgId`.
- Duplicate `clientMsgId` over HTTP returns the same `messageId` and does not create a second row.
- Duplicate `clientMsgId` over WebSocket returns the existing ID in `ACK`.
- Non-member send returns 403.
- Group offline: A sends; B fetches and consumes; C still gets the message on their first fetch. This validates the member cursor.
- Invalid token closes with 1008.
- The WS handler does not transform payload strings. Test with a payload containing unusual characters, spaces, and base64 padding, and assert exact equality.

---

### Stage 6 — Files

**Goal:** Encrypted blob upload and download with no content inspection.

**Deliverables:**

- `model/FileAttachment.java`.
- `dao/FileAttachmentDao.java`, `dao/FileAttachmentDaoImpl.java`.
- `service/FileService.java`, `service/FileServiceImpl.java`.
- `http/FileServlet.java`.
- `dto/FileUploadResponse.java`.
- `util/FileUtil.java` for safe path resolution and size-limited copy.

**API:**

- `POST /api/files` with `application/octet-stream` → `201 {fileId, size}`.
- `GET /api/files/{fileId}` → raw ciphertext bytes with `application/octet-stream`.

**Design decisions:**

- Maximum 25 MB. Enforce in two places:
  - Reject a declared `Content-Length` above the limit with 413 before reading.
  - Copy through a counting stream that aborts at the limit even when `Content-Length` is absent or false.
- Generate a UUID filename. Store a relative path such as `files/<uuid>.bin` under `KIWI_UPLOAD_DIR`.
- Never use a client-supplied filename.
- Write to a temporary file in the upload directory, then move atomically to the final name. Insert the DB row after the move. If the insert fails, delete the file.
- If the move fails after the DB row exists, delete the row in a compensating transaction and delete the temp file.
- `FileAttachment` stores only `fileId`, `uploaderId`, `storagePath`, `ciphertextSize`, `createdAt`. No content, no hash, no plaintext metadata.
- Download resolves the stored path under `KIWI_UPLOAD_DIR` and verifies it stays inside the root. This blocks path traversal even if the DB is corrupted.
- Any authenticated user may download, per contract.
- Missing file on disk but present row returns 404, not 500.
- Stream in chunks. Do not load the whole file into memory.

**Tests and gate:**

- Upload 5 MB of random bytes. Download and compare SHA-256 of the bytes; assert equality. This is acceptance 8.
- DB row contains only path and size, no blob.
- Upload above 25 MB returns 413 and leaves no orphan file.
- Upload with a lying `Content-Length` is cut off at the limit.
- Download with a missing file returns 404.
- Path traversal attempt in a corrupted row is rejected.
- The servlet and service contain no `Cipher` or Base64 decode of the body.

---

### Stage 7 — Polish and submission evidence

**Goal:** Make the MVP demonstrable, documented, and auditable.

**Deliverables:**

- `README.md` covering prerequisites, Oracle setup, environment table, build, run, test, architecture note, and pointers to `MVP.md` §4 and §12.
- `CorsFilter` gated by `KIWI_CORS_ORIGIN`.
- `SecurityInvariantTest` source scanner.
- Full JUnit smoke suite.
- Optional integration test profile.
- Logging review.
- Final `schema.sql` verification on a fresh Oracle schema.
- `docs/` stage report and any demo notes.

**Design decisions:**

- CORS disabled by default. Enable only for a concrete browser origin.
- Smoke test uses a real server on port 0 and Java `HttpClient`.
- Integration tests use env vars and skip when Oracle is unavailable. Do not silently pass by skipping in CI; the final acceptance run must use a real Oracle instance.
- The README must state that the server cannot read message content and list the classes that prove it.
- `gradlew.bat test` must pass without Oracle for unit tests. Integration tests are tagged and run explicitly.

**Tests and gate:**

- All ten acceptance criteria from MVP.md §15 pass.
- `grep` for `Cipher.getInstance` and `.doFinal(` under `service/`, `http/`, `ws/`, `dao/` returns zero matches.
- `grep` for `System.out` and sensitive log patterns returns no accidental payload logging.
- Fresh Oracle schema apply, then full smoke run.
- README commands work from a clean checkout.

---

## 7. Cross-Cutting Test Matrix

| Area | Unit test, no DB | Oracle integration | Notes |
|---|---|---|---|
| Config | Yes | No | Missing secret, bad port, short secret |
| JSON envelope | Yes | No | Nulls, Instant format, error shape |
| JWT | Yes | No | Valid, expired, tampered, wrong secret |
| BCrypt | Yes | No | Hash and verify, wrong password |
| Pre-key atomicity | No | Yes | Concurrent consume |
| Direct idempotency | No | Yes | Concurrent create |
| Group metadata | No | Yes | Byte-for-byte CLOB |
| Message dedup | No | Yes | Concurrent duplicate |
| Offline delivery | No | Yes | 100-message acceptance |
| WebSocket relay | Yes, with fake service | Yes | Exact payload equality |
| File round trip | No | Yes | 5 MB random |
| Security invariants | Yes | No | Source scanner |

Integration tests read:

- `KIWI_TEST_DB_URL`
- `KIWI_TEST_DB_USER`
- `KIWI_TEST_DB_PASSWORD`

They use a dedicated schema or a clean user. They must not touch production data.

---

## 8. Target File Tree

```
kiwi-server/
├── build.gradle
├── settings.gradle
├── gradlew, gradlew.bat
├── gradle/wrapper/
├── README.md
├── MVP.md
├── docs/
│   └── rebuild-stage-plan.md
├── src/main/resources/schema.sql
├── src/main/java/com/kiwi/server/
│   ├── Main.java
│   ├── config/
│   │   ├── AppConfig.java
│   │   └── Database.java
│   ├── exception/
│   │   ├── ApiException.java
│   │   ├── ConflictException.java
│   │   ├── ForbiddenException.java
│   │   ├── GlobalExceptionHandler.java
│   │   ├── NotFoundException.java
│   │   ├── PayloadTooLargeException.java
│   │   ├── UnauthorizedException.java
│   │   └── ValidationException.java
│   ├── auth/
│   │   ├── AuthFilter.java
│   │   ├── AuthService.java
│   │   ├── AuthServiceImpl.java
│   │   └── JwtUtil.java
│   ├── model/
│   │   ├── User.java
│   │   ├── Profile.java
│   │   ├── KeyBundle.java
│   │   ├── OneTimePreKey.java
│   │   ├── Conversation.java
│   │   ├── DirectConversation.java
│   │   ├── GroupConversation.java
│   │   ├── GroupMember.java
│   │   ├── GroupOwner.java
│   │   ├── Message.java
│   │   └── FileAttachment.java
│   ├── dao/
│   │   ├── UserDao.java, UserDaoImpl.java
│   │   ├── ProfileDao.java, ProfileDaoImpl.java
│   │   ├── KeyBundleDao.java, KeyBundleDaoImpl.java
│   │   ├── ConversationDao.java, ConversationDaoImpl.java
│   │   ├── MessageDao.java, MessageDaoImpl.java
│   │   └── FileAttachmentDao.java, FileAttachmentDaoImpl.java
│   ├── service/
│   │   ├── KeyService.java, KeyServiceImpl.java
│   │   ├── ConversationService.java, ConversationServiceImpl.java
│   │   ├── MessageService.java, MessageServiceImpl.java
│   │   └── FileService.java, FileServiceImpl.java
│   ├── dto/
│   ├── view/
│   │   ├── JsonUtil.java
│   │   └── ViewMapper.java
│   ├── http/
│   │   ├── BaseServlet.java
│   │   ├── AuthServlet.java
│   │   ├── HealthServlet.java
│   │   ├── KeyServlet.java
│   │   ├── ConversationServlet.java
│   │   ├── MessageServlet.java
│   │   ├── FileServlet.java
│   │   └── NotFoundServlet.java
│   ├── ws/
│   │   ├── WsServlet.java
│   │   ├── ChatWebSocket.java
│   │   └── WsSessionRegistry.java
│   └── util/
│       ├── HttpUtil.java
│       └── FileUtil.java
└── src/test/java/com/kiwi/server/
    ├── HealthSmokeTest.java
    ├── SecurityInvariantTest.java
    └── ... stage tests
```

Layout note: MVP.md §13 puts `AuthService` under `auth/`. Keep `AuthService` and `AuthServiceImpl` in `auth/`, not `service/`. The service layer still depends on the interface. Do not duplicate the class.

---

## 9. Acceptance Criteria Mapping

| # | Criterion | Stage | Verification |
|---|---|---|---|
| 1 | Server starts and logs port | 1 | Start with valid env; log line |
| 2 | Register then login returns valid JWT | 2 | HTTP smoke test |
| 3 | Two consumes return different keys; third returns 404 | 3 | Integration concurrency test |
| 4 | Direct create is idempotent | 4 | Repeat call and concurrent call |
| 5 | Group of 3 sees byte-identical encryptedMeta | 4 | Integration test |
| 6 | 100 offline messages then none | 5 | Integration test |
| 7 | Two WS clients relay identical payloads; ACK | 5 | WS integration test |
| 8 | 5 MB file round-trips byte-identically | 6 | Integration test |
| 9 | Ciphertext columns verbatim | 2–6 | Exact string assertions, no trims |
| 10 | No content crypto imports | 1–7 | Source scanner test |

---

## 10. Risks and Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| Oracle XE not installed or DB unreachable | Stages 2–6 cannot be accepted | Verify `sqlplus` and XEPDB1 before stage 2; use env-gated integration tests; document setup |
| Gradle 8.10 download blocked | Build fails | Wrapper uses `services.gradle.org`; verify network before stage 1; keep wrapper jar |
| Jetty ee10 WebSocket wiring differs from core handler | Stage 5 rework | Use `JettyWebSocketServletContainerInitializer` from the ee10 WebSocket artifact, confirmed for 12.0.40 |
| CLOB handling loses bytes | Acceptance 5 and 9 fail | Character-stream writes; exact string tests; no trim |
| Group delivery flag is single-recipient | Messages lost for group members | Member cursor extension; test A/B/C |
| Concurrent direct create duplicates | Acceptance 4 fails | User-row locking in ascending order |
| Concurrent pre-key consume duplicates | Acceptance 3 fails | `SELECT ... FOR UPDATE` in one transaction |
| JWT secret too short | Security weakness | Fail boot below 32 bytes |
| Token in WS query logged | Credential leak | Do not enable request logging with query strings; redact |
| File upload path traversal | Local file exposure | UUID paths; canonical root check |
| Large upload exhausts disk | DoS | 25 MB hard cap; temp file cleanup |
| Error responses leak internals | Information disclosure | Global handler returns generic 500 message |
| Course requires no schema changes | Group delivery limitation | Document the member cursor as a minimal extension; fallback is global delivered |

---

## 11. Execution Checklist

- [ ] Stage 0: remove prototype.
- [ ] Stage 1: Gradle 8.10, ee10 boot, config, database helper, schema, health, 404, smoke test.
- [ ] Stage 2: users, profiles, BCrypt, JWT, auth filter, register/login.
- [ ] Stage 3: key bundles, atomic consume, concurrency test.
- [ ] Stage 4: conversation hierarchy, direct idempotency, groups, membership, metadata.
- [ ] Stage 5: messages, dedup, offline cursor, WebSocket relay, ACK.
- [ ] Stage 6: file upload/download, 25 MB cap, byte-identical round trip.
- [ ] Stage 7: CORS, README, source scanner, full smoke suite, acceptance run.
- [ ] Final: run all ten acceptance criteria on a fresh Oracle schema.
- [ ] Final: confirm no server-side content crypto imports.

---

## 12. Immediate Scope of This Rebuild

This change implements Stage 0 and Stage 1 only:

- Remove the prototype package and Kotlin build files.
- Add the Gradle 8.10 Groovy build.
- Add the full Oracle schema.
- Add config, database helper, response envelope, JSON utility, exception hierarchy, base servlet, health, not-found, and `Main`.
- Add the health smoke test.
- Keep stages 2–7 as the documented plan above.

Stages 2–7 start only after Stage 1 builds and its gate passes.
