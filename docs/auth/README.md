# KIWI Server Authentication

Complete reference for account registration, login, logout, current-user lookup,
JWT authentication, and server-side session revocation.

Source of truth for the database: `src/main/resources/schema.sql`.

## 1. Summary

KIWI uses a JWT bearer token backed by a server-side session row.

- The JWT is signed with HS256 and is the client credential.
- Every protected request checks the JWT and the matching `auth_sessions` row.
- Logout and a newer login take effect immediately because the session row is
  revoked.
- One user has at most one active session. A successful login revokes all older
  sessions for that user.
- Registration creates the user and an empty profile. It does not return a
  token.
- There is no refresh token. After the token expires, the client logs in again.

The server remains a blind relay. Authentication covers account access only.
Message content, file content, and key material stay opaque.

## 2. Quick Start

### 2.1 Prerequisites

- Java 21
- PostgreSQL running and reachable
- Database and schema created
- `.env` file with a valid JWT secret and database credentials

### 2.2 Configure

Copy `.env.example` to `.env` and set values:

```dotenv
KIWI_PORT=8080
KIWI_DB_URL=jdbc:postgresql://localhost:5432/mydb
KIWI_DB_USER=postgres
KIWI_DB_PASSWORD=change-me
KIWI_JWT_SECRET=change-me-to-a-32-byte-secret-0000
KIWI_TOKEN_TTL_MIN=1440
KIWI_UPLOAD_DIR=uploads
```

`KIWI_JWT_SECRET` must contain at least 32 UTF-8 bytes. There is no default.
Generate a value without committing it:

```powershell
openssl rand -base64 48
```

Never commit `.env`. It is ignored by `git`.

### 2.3 Initialize the database

The database must already exist. `schema.sql` creates tables, not the database.

```powershell
psql -h localhost -p 5432 -U postgres -d mydb `
  -v ON_ERROR_STOP=1 `
  -f src/main/resources/schema.sql
```

`ON_ERROR_STOP=1` is required. Without it, `psql` can report success after a
partial failure. The schema is not idempotent; apply it to an empty database.
Do not uncomment the destructive `DROP TABLE` block on a database that contains
data.

Verify:

```sql
SELECT table_name
FROM information_schema.tables
WHERE table_schema = 'public'
ORDER BY table_name;

SELECT indexname
FROM pg_indexes
WHERE schemaname = 'public'
  AND indexname = 'ux_auth_sessions_one_active';

SELECT count(*) FROM users;
SELECT count(*) FROM auth_sessions;
```

Expected: nine application tables exist, the active-session index exists, and
both row counts are zero on a fresh database.

### 2.4 Build and run

```powershell
.\gradlew.bat clean test
.\gradlew.bat run
```

Default port: `8080`. The public liveness route is `GET /api/health`.

## 3. Architecture

Request path:

```text
HTTP request
  -> AuthFilter                 (/api/* except public routes)
  -> AuthServlet                (/api/auth/*)
  -> AuthService
  -> DAOs
  -> PostgreSQL
```

Main components:

| Component | Responsibility |
|---|---|
| `auth/AuthFilter.java` | Extract bearer token, authenticate, set request attributes, reject with `401` |
| `auth/AuthServiceImpl.java` | Register, login, authenticate, current account, logout |
| `auth/AuthValidator.java` | Username and password rules |
| `auth/services/BCryptPasswordHasher.java` | BCrypt cost 12, 72-byte cap |
| `auth/services/JwtTokenService.java` | HS256 issue and parse |
| `http/AuthServlet.java` | HTTP routes, status codes, DTO mapping |
| `view/AuthViewMapper.java` | Entity to DTO mapping |
| `dao/UserDaoImpl.java` | `users` persistence |
| `dao/ProfileDaoImpl.java` | `profiles` persistence |
| `dao/AuthSessionDaoImpl.java` | `auth_sessions` persistence and revocation |

`Main` is the only place that constructs the DAOs, hasher, token service,
`AuthService`, filter, and servlet.

## 4. Configuration

`AppConfig` reads these variables from `.env`:

| Variable | Required | Default | Notes |
|---|---:|---|---|
| `KIWI_PORT` | No | `8080` | HTTP listen port |
| `KIWI_DB_URL` | No | `jdbc:postgresql://localhost:5432/mydb` | PostgreSQL JDBC URL |
| `KIWI_DB_USER` | No | `postgres` | Database user |
| `KIWI_DB_PASSWORD` | Yes | none | Database password |
| `KIWI_JWT_SECRET` | Yes | none | At least 32 UTF-8 bytes |
| `KIWI_TOKEN_TTL_MIN` | No | `1440` | Access-token lifetime in minutes |
| `KIWI_UPLOAD_DIR` | No | `uploads` | Created at startup |

Boot fails when a required value is missing, the JWT secret is shorter than 32
bytes, the port is outside `0..65535`, or the token TTL is not positive.
Configuration errors do not reveal secret values.

## 5. Database

### 5.1 Authentication tables

`users`:

- `id` identity primary key
- `username` unique and case-sensitive, 3 to 100 characters
- `password_hash` BCrypt output, never returned or logged
- `created_at`, `deleted_at`
- `deleted_at IS NOT NULL` means the account is soft-deleted

`profiles`:

- One row per user, created empty during registration
- `display_name` is nullable and opaque to the server
- `avatar_blob_id` exists for a later feature

`auth_sessions`:

```sql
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
```

Indexes:

- `ux_auth_sessions_one_active` is a unique partial index on `user_id` where
  `revoked_at IS NULL`. It enforces one active session per user.
- `idx_auth_sessions_expiry` supports expiry cleanup.

`ON DELETE CASCADE` removes sessions when a user is hard-deleted. Soft deletion
keeps the rows, but the auth layer rejects the user.

### 5.2 Password storage

- BCrypt cost 12
- Passwords are 8 to 72 UTF-8 bytes
- Spaces are significant and are not trimmed
- Inputs over 72 bytes are rejected before BCrypt runs, because BCrypt ignores
  bytes beyond 72

The raw password is never stored, returned, or logged.

## 6. API Contract

### 6.1 Envelope

Every response uses the same shape:

```json
{"success": true, "message": null, "data": {}}
```

Errors:

```json
{"success": false, "message": "Error text", "data": null}
```

### 6.2 Authentication header

Protected routes require:

```http
Authorization: Bearer <jwt>
```

The scheme is case-insensitive. Missing, empty, or malformed bearer headers are
treated as unauthenticated.

### 6.3 Route access

Public:

- `GET /api/health`
- `POST /api/auth/register`
- `POST /api/auth/login`
- `OPTIONS` requests pass the filter, but CORS headers are not emitted yet
- `POST /api/files` - authenticated by a single-use `Authorization: Delivery
  <token>` header instead of a JWT. See
  `docs/key-bundle-and-file-attachments.md`.

Protected:

- `POST /api/auth/logout`
- `GET /api/auth/me`
- Every other `/api/*` route, including `/api/keys/*`
- Unknown `/api/*` routes

WebSocket:

- `GET /ws?token=<jwt>` is outside `/api/*` and bypasses `AuthFilter`.
- The upgrade verifies the JWT and `auth_sessions` row itself.
- Missing or invalid tokens close with `1008`.
- Login from a new installation and logout close the revoked socket.
- See `docs/group-chat-websocket.md`.

Unknown `/api/*` behavior:

- Without a token: `401`
- With a valid token: reaches `NotFoundServlet` and returns `404`

### 6.4 Endpoint summary

| Method | Path | Auth | Success |
|---|---|---:|---:|
| `POST` | `/api/auth/register` | No | `201` |
| `POST` | `/api/auth/login` | No | `200` |
| `POST` | `/api/auth/logout` | Yes | `200` |
| `GET` | `/api/auth/me` | Yes | `200` |
| `GET` | `/api/health` | No | `200` |

### 6.5 Register

```http
POST /api/auth/register
Content-Type: application/json

{"username": "alice", "password": "correct horse battery staple"}
```

Response `201`:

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

Rules:

- Username is trimmed and stored with its submitted case.
- Username length is 3 to 100 Unicode code points.
- Control characters are rejected.
- Password length is 8 to 72 UTF-8 bytes.
- User and empty profile are inserted in one transaction.
- Duplicate exact username returns `409`.
- `Alice` and `alice` are different accounts.
- Response never contains a password hash or a token.

### 6.6 Login

```http
POST /api/auth/login
Content-Type: application/json

{"username": "alice", "password": "correct horse battery staple"}
```

Response `200`:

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

Bad credentials return `401`:

```json
{"success": false, "message": "Invalid username or password", "data": null}
```

The same status and body are used for:

- Unknown username
- Wrong password
- Soft-deleted user
- Password over 72 UTF-8 bytes

Login details:

- Unknown usernames are checked against a fixed dummy BCrypt hash so timing stays
  closer to a wrong-password check.
- Password verification happens before the database transaction, so BCrypt work
  does not hold a row lock.
- The transaction locks the user row, revokes all active sessions, and inserts
  the new session.
- The JWT is signed after the session commit. If signing fails, the new session
  is revoked.
- Two simultaneous logins can both return tokens, but only the last committed
  session stays active. The other token returns `401`.

### 6.7 Logout

```http
POST /api/auth/logout
Authorization: Bearer <jwt>
```

Response `200`:

```json
{"success": true, "message": null, "data": null}
```

The session identified by the JWT `sid` claim is revoked. Every later request
with that token returns `401`. Calling logout again with the same token returns
`401` from the filter.

### 6.8 Current user

```http
GET /api/auth/me
Authorization: Bearer <jwt>
```

Response `200`:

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

If the profile row is missing, `displayName` is `null`. The response never
contains the password hash.

### 6.9 Error statuses

| Status | Cases |
|---:|---|
| `400` | Missing fields, malformed JSON, invalid username or password format |
| `401` | Bad credentials; missing, malformed, expired, tampered, revoked, or orphaned token; soft-deleted user |
| `405` | Wrong HTTP method; response includes `Allow` |
| `409` | Duplicate exact username |
| `413` | JSON request body over 1 MiB |
| `500` | Unexpected failure; generic message only |

Every `401` response includes:

```http
WWW-Authenticate: Bearer
```

### 6.10 Manual smoke test

```powershell
# Register
curl.exe -i -X POST http://localhost:8080/api/auth/register `
  -H "Content-Type: application/json" `
  -d '{"username":"alice","password":"correct horse battery staple"}'

# Login
curl.exe -i -X POST http://localhost:8080/api/auth/login `
  -H "Content-Type: application/json" `
  -d '{"username":"alice","password":"correct horse battery staple"}'

# Current user
curl.exe -i http://localhost:8080/api/auth/me `
  -H "Authorization: Bearer <jwt>"

# Logout
curl.exe -i -X POST http://localhost:8080/api/auth/logout `
  -H "Authorization: Bearer <jwt>"
```

Register and login are public. Me and logout require the token from login.

## 7. Token and Session Lifecycle

### 7.1 JWT claims

| Claim | Value |
|---|---|
| `iss` | `kiwi-server` |
| `sub` | User ID as a decimal string |
| `username` | Username at login time |
| `sid` | Session UUID |
| `iat` | Issue time |
| `exp` | Issue time plus `KIWI_TOKEN_TTL_MIN` |

Algorithm: HS256.

Verification requires a valid signature, issuer `kiwi-server`, and an unexpired
token. Any parse or verification failure becomes:

```json
{"success": false, "message": "Authentication required", "data": null}
```

The raw token is never logged.

### 7.2 Per-request authentication

For every protected route, `AuthFilter`:

1. Extracts the bearer token.
2. Parses and verifies the JWT.
3. Loads the `auth_sessions` row by `sid` and `sub`.
4. Requires `revoked_at IS NULL` and `expires_at > now()`.
5. Loads the user and requires `deleted_at IS NULL`.
6. Sets `authUserId`, `authUsername`, and `authSessionId` request attributes.
7. Continues the filter chain.

A missing session, revoked session, expired session, missing user, or
soft-deleted user returns `401`. The filter fails closed.

### 7.3 One active session

A successful login revokes every active session for the user before inserting
the new one. The user row lock serializes concurrent logins. The unique partial
index is the database-level second guard.

Expired but unrevoked rows are also revoked during the next login. This keeps
them from blocking the unique partial index.

### 7.4 Expiry and cleanup

`AuthSessionDao.deleteExpired(Instant cutoff)` exists, but no scheduled cleanup
job runs. Expired sessions are rejected on every request and revoked during the
next login. A production deployment can add a periodic cleanup job using the
existing DAO method and `idx_auth_sessions_expiry`.

## 8. Security Model

- BCrypt cost: 12
- Password length: 8 to 72 UTF-8 bytes
- Usernames: trimmed, case-sensitive, 3 to 100 characters, no control characters
- Unknown username and wrong password return the same `401` body
- Soft-deleted users cannot log in and existing tokens stop working
- JWT secret: required at boot, at least 32 UTF-8 bytes, never committed
- Session revocation is checked on every protected request
- One active session per user, enforced by the row lock and unique partial index
- All SQL uses `PreparedStatement`
- Error responses never contain stack traces or SQL text
- Logs do not contain passwords, password hashes, raw tokens, or session IDs
- Startup logs do not print the database URL
- `User.passwordHash` is `transient`, and API responses use DTOs
- `/api/health` is the only operational public API route
- Authentication fails closed for unknown `/api/*` routes

## 9. Testing

Run the full suite:

```powershell
.\gradlew.bat clean test
```

Integration tests need a real PostgreSQL database:

```powershell
$env:KIWI_TEST_DB_URL="jdbc:postgresql://localhost:5432/mydb"
$env:KIWI_TEST_DB_USER="postgres"
$env:KIWI_TEST_DB_PASSWORD="<password>"
.\gradlew.bat clean test
```

When these variables are absent, integration tests skip with an explicit
message. The final acceptance run must use a real PostgreSQL instance, not
skips.

Coverage:

| Area | Test |
|---|---|
| Config parsing | `HealthSmokeTest` |
| Username and password rules | `AuthValidatorTest` |
| BCrypt | `BCryptPasswordHasherTest` |
| JWT issue and parse | `JwtTokenServiceTest` |
| Filter behavior | `AuthFilterTest` |
| Serialization safety | `AuthSerializationTest` |
| DAO transactions and sessions | `AuthDaoIntegrationTest` |
| Register, login, revocation, concurrency | `AuthServiceIntegrationTest` |
| Full HTTP flow and status codes | `AuthHttpIntegrationTest` |
| Database connectivity | `DatabaseConnectionTest` |

Tests clean up their own rows and leave `users` and `auth_sessions` empty.

## 10. Operations and Troubleshooting

### Boot failures

`KIWI_JWT_SECRET is required`

No secret was loaded. Check `.env` and the working directory.

`KIWI_JWT_SECRET must be at least 32 UTF-8 bytes`

The secret is too short. Generate a new one and restart.

`KIWI_DB_PASSWORD is required`

The database password is missing from `.env`.

`JWT secret must be at least 32 UTF-8 bytes`

The secret reached `JwtTokenService` but failed its own validation.

### Runtime responses

- `401` after login: token expired, session revoked by a newer login, logout
  already happened, account soft-deleted, or the JWT secret changed.
- `401` on an unknown `/api/*` path: authentication runs before routing.
- `404` on an unknown `/api/*` path: token was valid and routing completed.
- `409` on register: exact username already exists. Check case.
- `500`: database unavailable or an unexpected server failure. Check server logs;
  the client receives only `Internal server error`.
- `405`: wrong method. Read the `Allow` header.

### Secret rotation

Changing `KIWI_JWT_SECRET` invalidates every existing token. Users must log in
again. There is no key rotation or overlap window yet.

### Database recovery

Sessions live in `auth_sessions`. If the table is lost, all tokens stop working.
If a user is hard-deleted, `ON DELETE CASCADE` removes the user's sessions.

## 11. Out of Scope and Known Gaps

Not implemented in this scope:

- Refresh tokens and sliding sessions
- Multi-device support; a new login always revokes the previous session
- Password reset, email verification, and account recovery
- Profile editing and avatar handling
- Account deletion and username reuse after soft delete
- Login rate limiting and lockout
- Sealed-sender message delivery tokens (`delivery_tokens` is used only for
  file uploads; see `docs/key-bundle-and-file-attachments.md`)
- CORS headers; `OPTIONS` passes the filter, but no CORS response is emitted
- Server-side message or file content crypto
- Scheduled expiry cleanup
- JWT key rotation

Production blockers:

- Add per-IP and per-username login throttling before exposing login publicly.
- Run a periodic expired-session cleanup job.
- Decide whether usernames must become case-insensitive before launch.

## 12. References

- Plan: `docs/auth-service-plan.md`
- Group chat and WebSocket: `docs/group-chat-websocket.md`
- Group chat plan: `docs/group-chat-websocket-plan.md`
- Schema: `src/main/resources/schema.sql`
- Auth package: `src/main/java/com/kiwi/server/auth/`
- Auth DAOs: `src/main/java/com/kiwi/server/dao/`
- HTTP routes: `src/main/java/com/kiwi/server/http/AuthServlet.java`
- Filter: `src/main/java/com/kiwi/server/auth/AuthFilter.java`
