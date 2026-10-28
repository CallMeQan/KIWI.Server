# KIWI Server — User Auth Service Plan

**Date:** 2026-10-25  
**Status:**

- Stage 0 complete (schema applied and verified).
- Stage 1 complete (models, DAOs, integration tests pass).
- Stage 2 complete (2026-10-26).
- Stage 3 complete (2026-10-26).
- Stage 4 complete (2026-10-26).
- Stage 5 complete (2026-10-26).

**Scope:** User registration, login, logout, current-user lookup, JWT authentication, and session revocation.  
**Base contract:** `src/main/resources/schema.sql` is the source of truth. `MVP.md` and `docs/rebuild-stage-plan.md` are stale where they say Oracle; the running stack is PostgreSQL.

---

## 1. Current State

Verified in the repository:

- Build: Java 21, Gradle, Jetty 12 `ee10`, Gson, JJWT 0.12.x, jBCrypt 0.4, PostgreSQL JDBC.
- `http/AuthServlet.java` implements register, login, logout, and current-user routing.
- `Main` wires DAOs -> `AuthService` -> `AuthFilter`/`AuthServlet`.
- `AuthFilter` protects `/api/*` except `/api/health`, `/api/auth/register`, `/api/auth/login`, and `OPTIONS`.
- PostgreSQL is running and `schema.sql` is applied. All nine application tables exist and the data tables are empty.
- `schema.sql` now includes `auth_sessions`; its unique partial index enforces one active session per user.
- `AppConfig` now defaults to PostgreSQL and exposes `from(Map)` for tests. Oracle references were removed from `AppConfig`, `Database`, and `.env.example`. The `.env.example` JWT secret is a 32+ byte placeholder.
- `HealthSmokeTest` expects an unknown `/api/*` route to return `401` without a token. `AuthHttpIntegrationTest` covers the `404` case with a valid token.
- `HealthSmokeTest.missingSecretsAbortConfiguration` now passes explicit maps to `AppConfig.from` and no longer reads the ambient `.env`.
- `DatabaseConnectionTest` is an env-gated JUnit integration test.
- Full suite: 44 tests, 0 failures, 0 skipped against real PostgreSQL. Covers concurrency, filter behavior, and serialization safety.
- Complete auth documentation: `docs/auth/README.md`.

**Stage 0 execution note (2026-10-25):** The database user `root` was granted `USAGE, CREATE` on schema `public`. `schema.sql` applied cleanly. Verification: nine tables, zero `users`, zero `auth_sessions`, and the expected `auth_sessions` indexes.

**Stage 1 execution note (2026-10-25):** Models and DAOs are implemented. `AuthDaoIntegrationTest` passes against PostgreSQL, covering user + profile insert, lookup, row lock, duplicate username, transaction rollback, session insert/find/revoke/expire, and the one-active-session constraint. Tests clean up after themselves and leave zero rows in `users`, `profiles`, and `auth_sessions`.

**Stage 2 execution note (2026-10-26):** Stage 2 code was already committed, but the worktree did not compile: `AuthServlet` had an unfinished `if ()` stub and `BaseServlet.requireMethod` had been removed while `HealthServlet` still called it. Restored `requireMethod`, replaced the stub, and isolated config tests from `.env` with `AppConfig.from`. The full suite passed against PostgreSQL: 32 tests, 0 failures, 0 skipped. Gate coverage includes register/login, duplicate `409`, identical bad-credential `401`, JWT expiry and tampering, older-session revocation, and rejection of passwords over 72 UTF-8 bytes.

**Stage 3 execution note (2026-10-26):** Added `AuthFilter`, `HttpUtil`, request/response DTOs, `AuthViewMapper`, `AuthServlet` routing, and `Main` wiring. The filter requires a bearer token on `/api/*` except `/api/health`, `/api/auth/register`, `/api/auth/login`, and `OPTIONS`. Unknown `/api/*` returns `401` without a token and `404` with a valid token. `AuthHttpIntegrationTest` covers the full register -> login -> me -> logout flow, duplicate `409`, identical bad-credential `401`, second-login revocation, missing/malformed/expired/tampered tokens, protected `/api/keys/*`, and method/validation errors. Full suite: 36 tests, 0 failures, 0 skipped; `users` and `auth_sessions` were left at zero rows. Stage 4 followed on 2026-10-26.

**Stage 4 execution note (2026-10-26):** Added a concurrent-login integration test: two simultaneous logins leave one active session and one valid token. Added filter unit tests with a stub `AuthService`, a case-sensitive username test, and serialization tests proving the password hash never reaches JSON. Removed the database URL from startup logs. Logging review found no auth code path that logs passwords, hashes, tokens, or session IDs. Clean suite: 44 tests, 0 failures, 0 skipped against real PostgreSQL. Verified nine application tables, `ux_auth_sessions_one_active`, `users=0`, and `auth_sessions=0`. Scheduled expiry cleanup remains optional and unimplemented; `AuthSessionDao.deleteExpired` is available.

**Stage 5 execution note (2026-10-26):** Added `docs/auth/README.md` with quick start, configuration, database initialization, API examples, JWT and session lifecycle, security model, testing, operations, troubleshooting, and out-of-scope gaps. The document covers real PostgreSQL integration variables, password rules, single-session behavior, and known production blockers: login rate limiting, scheduled session cleanup, and the case-sensitivity decision. All acceptance criteria pass; the stage plan is complete.

---

## 2. Decisions

These are the calls made for this plan. They can be changed before implementation starts.

1. **PostgreSQL only.** Remove Oracle leftovers from config, comments, and tests.
2. **Add one table: `auth_sessions`.** The existing schema requires single-active-session behavior but has nowhere to store it. The database is uninitialized, so adding the table now avoids a migration.
3. **JWT access token plus server-side session check.** The JWT is the bearer credential. Each request also checks that its session row is active, so logout and new-login revocation take effect immediately.
4. **One active session per user.** A successful login revokes every other active session for that user before creating the new one. This matches the schema header.
5. **No refresh token.** Token lifetime comes from `KIWI_TOKEN_TTL_MIN`, default 1440 minutes (24 hours). After expiry, the user logs in again.
6. **Register does not return a token.** Registration creates the account; the client calls login next. This follows the existing `MVP.md` contract.
7. **Case-sensitive usernames.** The existing `uk_users_username` constraint is case-sensitive and the schema comment says so. Do not silently lowercase usernames.
8. **BCrypt cost 12.** Passwords are 8–72 UTF-8 bytes. The 72-byte cap is deliberate because BCrypt ignores bytes beyond 72; rejecting long passwords is safer than silently truncating them.
9. **Auth filter fails closed.** Every `/api/*` route requires a token except `/api/health`, `/api/auth/register`, `/api/auth/login`, and `OPTIONS`. An unauthenticated unknown `/api/*` route returns `401`; an authenticated unknown route reaches `NotFoundServlet` and returns `404`.
10. **No delivery tokens in this scope.** `delivery_tokens` exists for sealed-sender submissions, but issuing and consuming those tokens is a separate feature.
11. **No profile editing, password reset, email verification, account deletion, multi-device support, or login rate limiting in this scope.** Those are documented as follow-ups.

---

## 3. API Contract

All responses use the existing envelope:

```json
{"success": true, "message": null, "data": {}}
```

All request bodies are JSON. All product routes except the three public routes require:

```http
Authorization: Bearer <jwt>
```

### 3.1 Endpoints

| Method | Path                 | Auth | Success | Purpose                                         |
|--------|----------------------|-----:|--------:|-------------------------------------------------|
| `POST` | `/api/auth/register` |   No |   `201` | Create account and empty profile                |
| `POST` | `/api/auth/login`    |   No |   `200` | Verify password, revoke old sessions, issue JWT |
| `POST` | `/api/auth/logout`   |  Yes |   `200` | Revoke the current session                      |
| `GET`  | `/api/auth/me`       |  Yes |   `200` | Return the authenticated user and profile       |
| `GET`  | `/api/health`        |   No |   `200` | Existing liveness endpoint                      |

### 3.2 Register

```http
POST /api/auth/register
Content-Type: application/json

{"username": "alice", "password": "correct horse battery staple"}
```

```json
{
  "success": true,
  "message": null,
  "data": {
    "userId": 1,
    "username": "alice",
    "displayName": null,
    "createdAt": "2026-10-25T12:00:00Z"
  }
}
```

- Username is trimmed and stored with its submitted case.
- Username length is 3–100 characters; control characters are rejected.
- Password length is 8–72 UTF-8 bytes; spaces are significant and are not trimmed.
- The profile row is created empty in the same transaction.
- Duplicate exact username returns `409`.
- The response never contains a password hash.

### 3.3 Login

```http
POST /api/auth/login
Content-Type: application/json

{"username": "alice", "password": "correct horse battery staple"}
```

```json
{
  "success": true,
  "message": null,
  "data": {
    "userId": 1,
    "username": "alice",
    "token": "<jwt>",
    "tokenType": "Bearer",
    "expiresAt": "2026-10-26T12:00:00Z"
  }
}
```

- Unknown username and wrong password both return `401` with the same body: `{"success":false,"message":"Invalid username or password","data":null}`.
- A soft-deleted user also returns the same `401`.
- A successful login revokes all other active sessions for the user.
- If two logins race, the user row is locked so the last committed login wins and only one session remains active.

### 3.4 Logout

```http
POST /api/auth/logout
Authorization: Bearer <jwt>
```

```json
{"success": true, "message": null, "data": null}
```

- Revokes the session identified by the JWT's `sid` claim.
- The old token returns `401` on every protected route after logout.
- Calling logout with an already-revoked token returns `401` from the filter.

### 3.5 Current user

```http
GET /api/auth/me
Authorization: Bearer <jwt>
```

```json
{
  "success": true,
  "message": null,
  "data": {
    "userId": 1,
    "username": "alice",
    "displayName": null,
    "createdAt": "2026-10-25T12:00:00Z"
  }
}
```

### 3.6 Error statuses

| Status | Case                                                                               |
|-------:|------------------------------------------------------------------------------------|
|  `400` | Missing fields, malformed JSON, invalid username or password format                |
|  `401` | Missing, malformed, expired, tampered, revoked, or orphaned token; bad credentials |
|  `405` | Wrong HTTP method for the route                                                    |
|  `409` | Duplicate username                                                                 |
|  `500` | Unexpected failure; generic message only                                           |

`UnauthorizedException` already causes `GlobalExceptionHandler` to add `WWW-Authenticate: Bearer`.

---

## 4. Database Initialization

### 4.1 Schema addition

Add this after `file_attachments` in `schema.sql` as section 9, before the background-job notes:

```sql
-- 9. AUTH_SESSIONS
-- Server-side session state for JWT revocation.
-- The JWT carries session_id as its "sid" claim; the server checks this
-- row on every authenticated request. One active session per user.
CREATE TABLE auth_sessions
(
    session_id UUID PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT ck_auth_sessions_expiry CHECK (expires_at > created_at),
    CONSTRAINT ck_auth_sessions_revoked CHECK (
        revoked_at IS NULL OR revoked_at >= created_at
    )
);

CREATE UNIQUE INDEX ux_auth_sessions_one_active
    ON auth_sessions (user_id)
    WHERE revoked_at IS NULL;

CREATE INDEX idx_auth_sessions_expiry
    ON auth_sessions (expires_at)
    WHERE revoked_at IS NULL;

COMMENT ON TABLE auth_sessions IS
    'Opaque server-side session records. The raw JWT is never stored.';

COMMENT ON COLUMN auth_sessions.session_id IS
    'UUID generated by the server; also carried in the JWT sid claim.';

COMMENT ON COLUMN auth_sessions.revoked_at IS
    'Non-NULL means logged out or superseded by a newer login.';
```

Why this shape:

- The unique partial index enforces one active session per user at the database level.
- Expired but unrevoked rows are revoked during the next login, so they do not block the unique index.
- No token hash is stored because the JWT is signed and cannot be forged from a session ID alone.
- `ON DELETE CASCADE` removes sessions when a user is hard-deleted.

### 4.2 Apply the schema

The database must already exist. `schema.sql` creates tables, not the database.

```powershell
psql -h localhost -p 5432 -U <user> -d <database> `
  -v ON_ERROR_STOP=1 `
  -f src/main/resources/schema.sql
```

`ON_ERROR_STOP=1` is required. Without it, `psql` can report success after partial failure.

Verify:

```sql
SELECT table_name
FROM information_schema.tables
WHERE table_schema = 'public'
ORDER BY table_name;

SELECT count(*) FROM users;
SELECT count(*) FROM auth_sessions;
```

Expected: all nine application tables exist, and both counts are zero.

Do not uncomment the destructive `DROP TABLE` block on a database that contains data. If the schema was partially applied, drop and recreate the empty database before retrying.

### 4.3 Config cleanup required before the schema run

- `AppConfig.DEFAULT_DB_URL`: change from Oracle to `jdbc:postgresql://localhost:5432/mydb`.
- `AppConfig.DEFAULT_DB_USER`: change from `kiwi` to `postgres`.
- `Database` comments and the driver error message: remove Oracle references.
- `.env.example`: change `KIWI_DB_USER` to `postgres` and replace `KIWI_JWT_SECRET=12345` with a clearly fake value of at least 32 UTF-8 bytes.
- `HealthSmokeTest`: change its Oracle JDBC URL to PostgreSQL. It does not connect during that test, but the stale URL is misleading.
- Keep `.env` out of version control. Never print its secrets in logs or documentation.

---

## 5. Code Layout

New and changed files, following the existing `interface + Impl` and constructor-injection style:

```text
src/main/java/com/kiwi/server/
├── Main.java                         # wire DAO -> service -> filter/servlet
├── auth/
│   ├── AuthService.java              # interface
│   ├── AuthServiceImpl.java          # register/login/authenticate/logout/account
│   ├── AuthFilter.java               # bearer extraction + session check
│   ├── PasswordHasher.java           # interface
│   ├── BCryptPasswordHasher.java     # jBCrypt cost 12
│   ├── TokenService.java             # interface
│   ├── JwtTokenService.java          # HS256 issue/parse
│   ├── AuthenticatedUser.java        # userId, username, sessionId
│   ├── LoginResult.java              # user, token, expiresAt, sessionId
│   └── UserAccount.java              # User + Profile
├── model/
│   ├── User.java
│   ├── Profile.java
│   └── AuthSession.java
├── dao/
│   ├── UserDao.java
│   ├── UserDaoImpl.java
│   ├── ProfileDao.java
│   ├── ProfileDaoImpl.java
│   ├── AuthSessionDao.java
│   └── AuthSessionDaoImpl.java
├── dto/
│   ├── RegisterRequest.java
│   ├── LoginRequest.java
│   ├── AuthResponse.java
│   └── UserResponse.java
├── view/
│   └── AuthViewMapper.java           # entity -> DTO only
├── http/
│   └── AuthServlet.java              # replace the stub
└── util/
    └── HttpUtil.java                 # bearer token extraction
```

`AuthService` stays under `auth/`, matching the existing plan. Controllers depend on `AuthService`; the service depends on DAO interfaces and on `PasswordHasher`/`TokenService`. `Main` is the only place that constructs implementations.

### 5.1 Model rules

- Classic POJOs with private fields and getters/setters.
- `User.passwordHash` is `private transient String` so an accidental Gson serialization cannot leak it. DTO mapping remains the real boundary.
- Timestamps map `TIMESTAMPTZ` to `Instant` through `OffsetDateTime` in JDBC.
- `AuthSession.sessionId` is `java.util.UUID`.
- No entity is serialized directly to a response.

### 5.2 DAO methods

```java
interface UserDao {
    User insert(User user);                         // INSERT ... RETURNING id
    Optional<User> findById(long userId);
    Optional<User> findByUsername(String username);
    boolean existsByUsername(String username);
    Optional<User> lockById(long userId);           // SELECT ... FOR UPDATE
}

interface ProfileDao {
    void insertEmpty(long userId);
    Optional<Profile> findByUserId(long userId);
}

interface AuthSessionDao {
    void insert(AuthSession session);
    Optional<AuthSession> findActive(UUID sessionId, long userId);
    int revokeAllActive(long userId, Instant revokedAt);
    boolean revoke(UUID sessionId, long userId, Instant revokedAt);
    int deleteExpired(Instant cutoff);
}
```

Rules:

- Use `PreparedStatement` everywhere; no string-built SQL.
- `UserDao.insert` uses PostgreSQL `RETURNING id` and maps a `23505` unique violation to `ConflictException("Username already exists")`.
- `lockById` may only be called inside `Database.inTransaction`.
- DAOs throw `DataAccessException` for unexpected SQL failures.
- No connection is held while writing an HTTP response.

---

## 6. Auth Flows

### 6.1 Register

```text
validate username/password
  -> hash password with BCrypt cost 12
  -> inTransaction:
       insert user (RETURNING id)
       insert empty profile
     commit
  -> return User
```

- One transaction covers both inserts.
- Duplicate username rolls back and returns `409`.
- A database failure returns a generic `500`; the client never sees SQL details.

### 6.2 Login

```text
find user by exact username
  -> if missing, verify against a fixed dummy BCrypt hash, then 401
  -> if deleted, 401
  -> verify password; on failure 401
  -> inTransaction:
       lock user row FOR UPDATE and re-check deleted_at
       revoke all active sessions for user
       insert new session (UUID, expiresAt)
     commit
  -> sign JWT with sid
  -> return LoginResult
```

- The dummy hash keeps unknown-user and wrong-password timing close.
- Password verification happens before the transaction so BCrypt work does not hold a row lock.
- The user-row lock serializes concurrent logins and prevents two active sessions.
- If JWT signing fails after commit, revoke the new session and return `500`.
- The JWT is signed after the session commit; the session row is the source of truth.

### 6.3 JWT

```text
algorithm: HS256
issuer:    kiwi-server
subject:   user id
username:  username
sid:       session UUID
iat:       issued-at
exp:       issued-at + KIWI_TOKEN_TTL_MIN
```

- Secret comes only from `KIWI_JWT_SECRET`, minimum 32 UTF-8 bytes. No default.
- Verification requires the signature, issuer, and expiry.
- Any parse or verification failure becomes `UnauthorizedException("Authentication required")`.
- Never log the raw token.

### 6.4 Request authentication

`AuthFilter` is mapped to `/api/*`:

1. `OPTIONS` passes through.
2. Exact public paths pass through: `/api/health`, `/api/auth/register`, `/api/auth/login`.
3. Everything else requires `Authorization: Bearer <token>`.
4. `AuthService.authenticate(token)` parses the JWT, checks `sid` and `sub`.
5. Session must be active (`revoked_at IS NULL`, `expires_at > now()`).
6. User must exist and `deleted_at IS NULL`.
7. On success, set request attributes: `authUserId`, `authUsername`, `authSessionId`.
8. On failure, write the standard `401` envelope. Do not call `sendError`.

Unknown `/api/*` routes therefore return `401` without a token and `404` with a valid token. Update `HealthSmokeTest` accordingly when the filter lands.

### 6.5 Logout and current user

- Logout reads `authUserId` and `authSessionId` from the filter and revokes that session.
- `/api/auth/me` loads the user and profile through `AuthService`, maps to `UserResponse`, and never exposes the hash.
- If the profile row is missing, return `displayName: null` rather than failing.

---

## 7. Security Rules

- Passwords: BCrypt cost 12, 8–72 UTF-8 bytes, never logged, never serialized, never returned.
- Unknown username and bad password: same status, same message, comparable timing.
- Soft-deleted users cannot log in or use existing tokens.
- JWT secret: at least 32 bytes, required at boot, never committed.
- Session revocation is checked on every request; logout is immediate.
- One active session per user, enforced by the unique partial index and the user-row lock.
- All SQL uses `PreparedStatement`.
- Error responses use the existing envelope and never include stack traces or SQL text.
- Logs may contain method, path, status, user ID, and exception class. They must not contain passwords, password hashes, raw tokens, or session IDs.
- Auth may use BCrypt and JWT HMAC. Message and file content remain opaque; no server-side content crypto is introduced.
- Rate limiting is not implemented; document it as a known gap. A production deployment needs a login throttle.

---

## 8. Stage Plan

### Stage 0 — Initialize the database and remove Oracle leftovers

**Deliverables**

- Add `auth_sessions` to `schema.sql`.
- Fix `AppConfig` PostgreSQL defaults and stale comments.
- Fix `.env.example` JWT secret placeholder.
- Add `AppConfig.from(Map<String, String>)` so config tests can supply values directly; keep `fromEnv()` as a thin loader wrapper.
- Rewrite `HealthSmokeTest.missingSecretsAbortConfiguration` to use empty and short-secret maps instead of the ambient `.env`.
- Update `HealthSmokeTest` JDBC URL.
- Convert `DatabaseConnectionTest` into a real JUnit integration test, or remove it. Do not leave a `main` method pretending to be a test.
- Apply `schema.sql` to the running database with `ON_ERROR_STOP=1`.
- Verify the nine tables and zero user rows.

**Gate**

- `psql` command exits `0`.
- `\dt` shows all tables including `auth_sessions`.
- `SELECT count(*) FROM users` returns `0`.
- `.\gradlew.bat test` passes before auth code is added. This requires the config-test fix above.

### Stage 1 — Models and DAOs

**Deliverables**

- `User`, `Profile`, `AuthSession`.
- `UserDao`/`Impl`, `ProfileDao`/`Impl`, `AuthSessionDao`/`Impl`.
- JDBC timestamp/UUID mapping.
- Duplicate-username mapping.
- Env-gated DAO integration test.

**Gate**

- Insert user and empty profile in one transaction.
- Find user by ID and username.
- Insert, find, revoke, and expire-check a session.
- Duplicate username produces `ConflictException`.
- No raw SQL string concatenation.

### Stage 2 — Password, JWT, and AuthService

**Deliverables**

- `PasswordHasher` + `BCryptPasswordHasher`.
- `TokenService` + `JwtTokenService`.
- `AuthService` + `AuthServiceImpl`.
- Internal `AuthenticatedUser`, `LoginResult`, `UserAccount`.
- Validation in the service.

**Gate**

- Register then login succeeds.
- Duplicate username returns `409`.
- Wrong password and unknown user return identical `401`.
- JWT verifies, expires, and rejects tampering.
- Login creates one active session and revokes older sessions.
- Password longer than 72 UTF-8 bytes is rejected before BCrypt.

### Stage 3 — HTTP endpoints, filter, and wiring

**Deliverables**

- Replace `AuthServlet` stub with register/login/logout/me routing.
- `AuthFilter`.
- `HttpUtil` bearer extraction.
- DTOs and `AuthViewMapper`.
- `Main` wiring: DAOs -> hasher/token service -> AuthService -> filter/servlet.
- Update `HealthSmokeTest` unknown-route expectation.

**Gate**

- Public health and register/login work without a token.
- `/api/auth/me` and `/api/auth/logout` require a token.
- Logout makes the old token return `401`.
- Second login makes the first token return `401`.
- Missing, malformed, expired, and tampered tokens return `401` with `WWW-Authenticate: Bearer`.
- Unknown `/api/*` is `401` without a token and `404` with one.
- `/api/keys/*` is protected by the filter.

### Stage 4 — Hardening and full tests

**Deliverables**

- Unit tests for validation, BCrypt, and JWT.
- Integration tests for register/login/revocation.
- Concurrency test for two simultaneous logins.
- Logging review.
- Optional expired-session cleanup query or scheduled job.

**Gate**

- `.\gradlew.bat clean test` passes.
- Integration tests pass against the running PostgreSQL database.
- No password hash or token appears in any response or log.
- All acceptance criteria below pass.

### Stage 5 — Documentation

**Deliverables**

- Update the project README or add `docs/auth-api.md` with endpoint examples.
- Document database initialization and required environment variables.
- Record the out-of-scope items and known gaps.

**Gate**

- A fresh checkout can initialize the database, start the server, register, login, call `/me`, and logout by following the documentation.

---

## 9. Test Matrix

| Area                         |             No DB | PostgreSQL | Notes                                                   |
|------------------------------|------------------:|-----------:|---------------------------------------------------------|
| Config parsing               |               Yes |         No | Missing/short secret, explicit map, PostgreSQL defaults |
| Username/password validation |               Yes |         No | Trim, length, control chars, 72-byte cap                |
| BCrypt hash/verify           |               Yes |         No | Cost 12, wrong password, long password                  |
| JWT issue/parse              |               Yes |         No | Valid, expired, tampered, wrong secret, wrong issuer    |
| Register transaction         |                No |        Yes | User + profile together, rollback on failure            |
| Duplicate username           |                No |        Yes | Exact case returns `409`; case variants are allowed     |
| Login and session insert     |                No |        Yes | One active row                                          |
| Session revocation           |                No |        Yes | Logout and second-login revoke                          |
| Auth filter                  | Yes, fake service |        Yes | Missing, malformed, expired, revoked                    |
| HTTP endpoints               |                No |        Yes | Full register -> login -> me -> logout flow             |
| Concurrent login             |                No |        Yes | Two logins leave one active session                     |
| Security scan                |               Yes |         No | No hash/token serialization or logging                  |

Integration tests read:

- `KIWI_TEST_DB_URL`
- `KIWI_TEST_DB_USER`
- `KIWI_TEST_DB_PASSWORD`

They use a dedicated test database or schema, truncate only their own tables, and skip with an explicit message when the variables are absent. The final acceptance run must use a real PostgreSQL instance, not skips.

Manual smoke flow:

```powershell
# Register
curl.exe -i -X POST http://localhost:8080/api/auth/register `
  -H "Content-Type: application/json" `
  -d '{"username":"alice","password":"correct horse battery staple"}'

# Login
curl.exe -i -X POST http://localhost:8080/api/auth/login `
  -H "Content-Type: application/json" `
  -d '{"username":"alice","password":"correct horse battery staple"}'

# Me (replace <token>)
curl.exe -i http://localhost:8080/api/auth/me `
  -H "Authorization: Bearer <token>"

# Logout
curl.exe -i -X POST http://localhost:8080/api/auth/logout `
  -H "Authorization: Bearer <token>"
```

---

## 10. Acceptance Criteria

1. `schema.sql` applies cleanly to an empty PostgreSQL database with `ON_ERROR_STOP=1`.
2. `auth_sessions` exists with its unique active-session index.
3. `POST /api/auth/register` returns `201`, creates one `users` row and one empty `profiles` row, and returns no token or hash.
4. Duplicate exact username returns `409`; `"Alice"` and `"alice"` remain distinct per the schema.
5. `POST /api/auth/login` returns a signed JWT and `expiresAt`.
6. `GET /api/auth/me` with that token returns the correct user and profile.
7. Wrong password and unknown username return the same `401` body.
8. `POST /api/auth/logout` revokes the session; the old token returns `401`.
9. A second successful login revokes the first token.
10. Expired, tampered, malformed, and missing tokens return `401` with `WWW-Authenticate: Bearer`.
11. Soft-deleted users cannot log in and existing tokens stop working.
12. No response or log contains `password_hash`, a raw password, or a raw JWT.
13. `/api/health` remains public; protected routes reject unauthenticated requests.
14. `.\gradlew.bat clean test` passes; the auth integration suite passes against PostgreSQL.

---

## 11. Out of Scope

- Refresh tokens and sliding sessions.
- Multi-device support. Login always revokes the previous session.
- Password reset, email verification, and account recovery.
- Profile editing and avatar handling.
- Account deletion and username reuse after soft delete.
- Login rate limiting and lockout.
- Sealed-sender `delivery_tokens` issuance or consumption.
- WebSocket authentication. When it is added, the JWT may travel in the query string, but query strings and tokens must never be logged.
- CORS. `OPTIONS` passes the filter, but no CORS headers are emitted yet.
- Server-side message or file content crypto.

---

## 12. Risks and Mitigations

| Risk                                                          | Impact                                                     | Mitigation                                                                          |
|---------------------------------------------------------------|------------------------------------------------------------|-------------------------------------------------------------------------------------|
| Schema header requires session revocation but no table exists | Auth cannot meet its own contract                          | Add `auth_sessions` before the first schema apply                                   |
| Two logins race and leave two active sessions                 | Single-session rule breaks                                 | Lock the user row in the login transaction; unique partial index as a second guard  |
| BCrypt silently truncates long passwords                      | Two different passwords can authenticate                   | Reject passwords over 72 UTF-8 bytes                                                |
| Case-sensitive usernames surprise users                       | `Alice` and `alice` are separate accounts                  | Document it; change the schema before launch if case-insensitive names are required |
| `AppConfig` still defaults to Oracle                          | Startup fails or connects to the wrong database            | Fix defaults and comments in Stage 0                                                |
| `.env.example` secret is too short                            | Server refuses to boot                                     | Replace the placeholder with a 32+ byte fake value                                  |
| Config tests read the real `.env`                             | Tests cannot simulate missing secrets; current suite fails | Add `AppConfig.from(Map)` and pass explicit maps in tests                           |
| Auth filter breaks the existing unknown-route test            | Test failure                                               | Update the expectation to `401` unauthenticated and test `404` with a valid token   |
| Per-request session lookup adds database load                 | Higher latency under load                                  | Accept for MVP; add a short-lived cache only if measurements require it             |
| No login throttle                                             | Brute-force risk                                           | Document as a known gap; add per-IP/per-username throttling before production       |
| Soft-deleted usernames stay reserved                          | Users cannot reuse names                                   | Accept for MVP; a partial unique index is a later schema change                     |
| JWT in a future WebSocket query string leaks via logs         | Credential theft                                           | Never log query strings; redact tokens                                              |

---

## 13. Implementation Order

1. Stage 0: database schema, config, and environment.
2. Stage 1: models and DAOs.
3. Stage 2: password hashing, JWT, and `AuthService`.
4. Stage 3: servlet, filter, and `Main` wiring.
5. Stage 4: tests and security review.
6. Stage 5: documentation.

No stage starts until its predecessor's gate passes.
