# KIWI Server

The server half of an end-to-end encrypted (E2EE) messenger. It checks who
users are, keeps track of conversations and members, stores messages, and sends
them to clients in real time.

**The server never reads message content.** It stores and relays ciphertext. It
never receives plain text, private keys, or file contents.

Full documentation is in [`docs/README.md`](docs/README.md).

## Features

- Accounts: register (with two public keys), login, logout, current account.
  One active session per user.
- Public key bundles and exact-username user search.
- Direct (1:1) conversations and groups with one owner. The owner can add
  members, make invite codes, kick, change group info, and delete the group.
- Group `epoch` that goes up when members change. New members cannot read older
  messages.
- Messages of type `TEXT`, `FILE_KEY`, and `SENDER_KEY`, with safe repeat
  (`clientMsgId`).
- Conversation history, and one sync stream with a cursor owned by the client.
- Encrypted file storage (up to 25 MiB) with single-use upload tokens.
- Realtime push over WebSocket, sent after the data is saved.

## Stack

Java 25, Gradle, Jetty 12 (servlets and WebSocket), PostgreSQL with plain JDBC,
Gson, JWT (HS256), BCrypt, SLF4J/Logback, JUnit 5.

## Requirements

- JDK 25
- PostgreSQL 16 or newer
- Docker (optional)

## Run locally

```powershell
Copy-Item .env.example .env
# edit .env: set KIWI_DB_PASSWORD and KIWI_JWT_SECRET (at least 32 bytes)
.\gradlew.bat migrate
.\gradlew.bat run
curl.exe -i http://localhost:8081/api/health
```

`migrate` creates the tables from `src/main/resources/schema.sql`. It is safe to
run again. The server does not create tables by itself. The `.env` file must
exist (it can be empty if you use real environment variables).

## Run with Docker

```powershell
Copy-Item .env.example .env
# edit .env: set KIWI_DB_PASSWORD and KIWI_JWT_SECRET
docker compose up --build
curl.exe -i http://localhost:8081/api/health
```

Compose starts PostgreSQL 16 (`db`) and the server (`server`). The container
entrypoint waits for the database and applies the schema before it starts the
server. Data is kept in the `kiwi-db` and `kiwi-uploads` volumes. Change the
published port with `KIWI_HOST_PORT` (default `8081`).

## Configuration

| Variable | Required | Default |
|---|---|---|
| `KIWI_DB_PASSWORD` | Yes | none |
| `KIWI_JWT_SECRET` (32+ bytes) | Yes | none |
| `KIWI_PORT` | No | `8080` (`.env.example` sets `8081`) |
| `KIWI_DB_URL` | No | `jdbc:postgresql://localhost:5432/mydb` |
| `KIWI_DB_USER` | No | `postgres` |
| `KIWI_TOKEN_TTL_MIN` | No | `1440` |
| `KIWI_UPLOAD_DIR` | No | `./uploads` |

See [`docs/configuration.md`](docs/configuration.md) for details.

## API in short

Base path `/api`. Every answer looks like
`{"success": true, "message": null, "data": {}}`. Protected routes need
`Authorization: Bearer <jwt>`. File upload uses `Authorization: Delivery <token>`.

| Area | Routes |
|---|---|
| Health | `GET /api/health` |
| Auth | `POST /api/auth/register`, `POST /api/auth/login`, `POST /api/auth/logout`, `GET /api/auth/me` |
| Users | `GET /api/users/search?username=` |
| Keys | `PUT /api/keys/bundle`, `GET /api/keys/bundle/{userId}` |
| Conversations | `/api/conversations` (direct, group, list, get, meta, members, invites, join, leave, delete) |
| Messages | `POST /api/messages`, `GET /api/messages/{conversationId}` |
| Sync | `GET /api/sync` |
| Files | `POST /api/files/token`, `POST /api/files`, `GET /api/files/{fileId}` |
| WebSocket | `ws://<host>:<port>/ws?token=<jwt>` |

Details: [HTTP API](docs/api/README.md) and [WebSocket](docs/websocket.md).

## Tests

```powershell
$env:KIWI_TEST_DB_URL="jdbc:postgresql://localhost:5432/kiwi_test"
$env:KIWI_TEST_DB_USER="postgres"
$env:KIWI_TEST_DB_PASSWORD="<password>"
.\gradlew.bat cleanTest test
```

Use a separate test database and apply the schema to it first. Without
`KIWI_TEST_DB_*`, database tests are skipped. See [`docs/setup.md`](docs/setup.md).

## Not included

HTTPS, rate limiting, CORS, delivery or read receipts, online status, push
notifications, multi-device support, automatic data clean-up, and running more
than one server process. See [`docs/security.md`](docs/security.md).
