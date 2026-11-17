# KIWI Server

Server half of a simple end-to-end encrypted (E2EE) messenger. The server
authenticates users, relays opaque ciphertext, stores messages for offline
sync, and never receives plaintext or private keys.

This is the server-side implementation of `expected_flow.md`. Detailed
documentation lives in [`docs/README.md`](docs/README.md).

## Stack

- Java 25, Gradle (Groovy), Jetty 12 ee10, native WebSocket
- PostgreSQL, plain JDBC (`PreparedStatement`, no ORM)
- Gson, jjwt HS256, BCrypt, SLF4J/Logback
- JUnit 5; database-backed tests run when `KIWI_TEST_DB_*` is set

## What the server does

- Register with username, password, public encryption key, and public
  identity signing key; returns an access JWT.
- Login, logout, current account.
- Store and return the two public keys of a user's bundle.
- Create/get direct conversations idempotently and race-safely.
- Create groups, add members (owner only), kick, leave, delete.
- Track a group `epoch`; bump it on member add, kick, and leave.
- Relay `TEXT`, `FILE_KEY`, and `SENDER_KEY` messages.
- Route `SENDER_KEY` packages only to their `recipient_id`.
- Store sender id from the authenticated session, never from the request.
- Provide one global sync stream with a client-managed cursor.
- Store encrypted file blobs with single-use delivery tokens.
- Push realtime events over WebSocket; persist before pushing.

The server does **not** decrypt, parse, or verify message content, Sender Keys,
or inner package signatures. It never sees private keys.

## Requirements

- JDK 25
- PostgreSQL 16+
- Gradle wrapper included

## Configuration

Copy `.env.example` to `.env`. Required:

```dotenv
KIWI_DB_PASSWORD=change-me
KIWI_JWT_SECRET=change-me-to-at-least-32-bytes-0000
```

Optional:

```dotenv
KIWI_PORT=8080
KIWI_DB_URL=jdbc:postgresql://localhost:5432/mydb
KIWI_DB_USER=postgres
KIWI_TOKEN_TTL_MIN=1440
KIWI_UPLOAD_DIR=uploads
```

## Database

The schema is versioned under `db/migration`:

- `V1__initial_schema.sql` — baseline
- `V2__expected_flow.sql` — destructive dev reset; attributed messages,
  `conversation.epoch`, two-key bundles, recipient-routed packages
- `V3__remove_group_invites.sql` — removes the old invite-code membership
- `V4__restore_group_invites.sql` — restores owner-issued invite codes with
  epoch-aware joins

`V2` truncates all user-owned data because old bundles and message identities
are invalid. Existing users must register again. This is intentional for the
course project.

```powershell
.\gradlew.bat migrate
```

## Run

```powershell
.\gradlew.bat run
curl.exe -i http://localhost:8080/api/health
```

## Docker

Build and run the server with PostgreSQL:

```powershell
Copy-Item .env.example .env
# edit .env: set KIWI_DB_PASSWORD and KIWI_JWT_SECRET
docker compose up --build
curl.exe -i http://localhost:8080/api/health
```

Compose starts PostgreSQL 16 as `db` and the server as `server`. The
entrypoint waits for the database, applies `db/migration`, then starts Jetty.
Data persists in the `kiwi-db` and `kiwi-uploads` volumes. Compose always uses
`jdbc:postgresql://db:5432/kiwi`; only the published host port is configurable
through `KIWI_HOST_PORT` (default `8080`).

Run the image alone:

```powershell
docker build -t kiwi-server .
docker run --rm -p 8080:8080 `
  -e KIWI_DB_URL=jdbc:postgresql://<host>:5432/mydb `
  -e KIWI_DB_USER=postgres `
  -e KIWI_DB_PASSWORD=<password> `
  -e KIWI_JWT_SECRET=<at-least-32-bytes> `
  -v kiwi-uploads:/app/uploads `
  kiwi-server
```

Migrations run automatically on every start. The container runs as the
non-root user `kiwi` and exposes `/api/health` as its Docker healthcheck.

## API

Base path `/api`. Every response uses:

```json
{"success": true, "message": null, "data": {}}
```

Protected routes require `Authorization: Bearer <jwt>`. File upload uses
`Authorization: Delivery <token>`.

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/health` | Liveness |
| POST | `/api/auth/register` | Account + keys + JWT |
| POST | `/api/auth/login` | JWT |
| POST | `/api/auth/logout` | Revoke session |
| GET | `/api/auth/me` | Current account |
| GET | `/api/users/search?username=` | Exact user lookup by username |
| PUT | `/api/keys/bundle` | Replace caller's two public keys |
| GET | `/api/keys/bundle/{userId}` | Fetch another user's bundle |
| POST | `/api/conversations/direct` | Idempotent 1:1 conversation |
| POST | `/api/conversations/group` | Create group; caller is owner |
| GET | `/api/conversations` | Caller's conversations |
| GET | `/api/conversations/{id}` | One conversation |
| PUT | `/api/conversations/{id}/meta` | Owner replaces encrypted metadata |
| POST | `/api/conversations/{id}/members` | Owner adds a member |
| POST | `/api/conversations/{id}/invites` | Owner mints one invite code |
| DELETE | `/api/conversations/{id}/invites` | Owner revokes the active code |
| POST | `/api/conversations/join` | Join a group with an invite code |
| POST | `/api/conversations/{id}/leave` | Member leaves; last owner deletes |
| DELETE | `/api/conversations/{id}/members/{userId}` | Owner kicks |
| DELETE | `/api/conversations/{id}` | Owner deletes group |
| POST | `/api/messages` | Persist and relay a message |
| GET | `/api/messages/{conversationId}?since=&limit=` | Conversation history |
| GET | `/api/sync?since=&limit=` | All-conversation sync stream |
| POST | `/api/files/token` | Mint single-use upload token |
| POST | `/api/files` | Upload encrypted blob |
| GET | `/api/files/{fileId}` | Download encrypted blob |

Message types: `TEXT`, `FILE_KEY`, `SENDER_KEY`. Group messages require an
`epoch` less than or equal to the conversation's current epoch. `SENDER_KEY`
requires a `recipientId` and is delivered only to that member.

Page sizes default to 100; maximum is 1000. The server never advances a sync
cursor; the client owns `since`.

Invite codes are owner-only, hashed at rest, unlimited-use while active, and
default to 24 hours. A group has at most one active code; minting a new one
revokes the old one. Kick revokes the active code. Invite codes are returned in
full only by the mint response.

Status codes: `400` malformed, `401` unauthenticated, `403` forbidden, `404`
not found, `405` wrong method, `409` conflict, `413` too large, `500` internal.

## WebSocket

```text
ws://<host>:<port>/ws?token=<jwt>
```

- Invalid/revoked token closes with `1008`.
- `PING` → `PONG`.
- Client sends `MESSAGE`; server persists, sends `ACK`, pushes `MESSAGE`.
- `ACK` carries `messageId`, `sequence`, `clientMsgId`, `duplicate`.
- `MESSAGE` push carries `senderId`, `recipientId`, `epoch`, `sequence`,
  ciphertext, IV, type, client message id.
- `SENDER_KEY` is pushed only to its recipient.
- Conversation events: `CONVERSATION_CHANGED` (reason + epoch + affected
  user), `CONVERSATION_REMOVED`, `CONVERSATION_DELETED`.
- HTTP history/sync remains the recovery path after reconnect.

## Security invariants

1. No content cryptography on the server.
2. `ciphertext`, `iv`, and `encryptedMeta` round-trip verbatim.
3. Sender id is server-derived; content is sealed.
4. Every send, fetch, sync, and socket message checks membership.
5. `SENDER_KEY` is routed only to `recipient_id`.
6. Owner-only group operations are enforced server-side.
7. Logs never contain passwords, JWTs, ciphertext, IVs, keys, or raw invite
   codes.
8. Invite codes are stored only as SHA-256 hashes.
9. `SecurityInvariantTest` enforces the no-content-crypto rule.

## Tests

```powershell
$env:KIWI_TEST_DB_URL="jdbc:postgresql://localhost:5432/mydb"
$env:KIWI_TEST_DB_USER="postgres"
$env:KIWI_TEST_DB_PASSWORD="<password>"
.\gradlew.bat cleanTest test
```

Without `KIWI_TEST_DB_*`, database-backed tests are skipped.
