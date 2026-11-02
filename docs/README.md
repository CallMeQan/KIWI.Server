# KIWI Server Documentation

KIWI is the server half of an end-to-end encrypted (E2EE) messenger. It
authenticates users, stores and relays opaque ciphertext, tracks conversation
membership, and pushes realtime events. The server never receives plaintext,
private keys, or decrypted file contents.

## Start here

| I need to... | Read |
|---|---|
| Understand the system | [Architecture](architecture.md) |
| Run it locally | [Deployment](deployment.md) |
| Know every environment variable | [Configuration](configuration.md) |
| Integrate a client | [HTTP API](api/README.md), [WebSocket](websocket.md) |
| Operate or troubleshoot it | [Runbook](runbook.md) |
| Understand the schema | [Database](database.md) |
| Review security claims | [Security](security.md) |
| Contribute code | [Development](development.md), [Testing](testing.md) |
| See the full feature list | [Feature catalog](features/README.md) |

## What the server does

- Registers accounts with two public keys and returns an access JWT.
- Logs users in and out, keeps one active session per user, and returns the
  current account.
- Stores and serves opaque public key bundles.
- Creates direct and group conversations, manages members, and enforces
  owner-only group operations.
- Stores and relays `TEXT`, `FILE_KEY`, and `SENDER_KEY` messages without
  reading their content.
- Tracks a group `epoch` and rejects messages from a future epoch.
- Routes `SENDER_KEY` packages only to their addressed recipient.
- Provides per-conversation history and a global, client-cursor sync stream.
- Stores encrypted file blobs behind single-use upload tokens.
- Pushes persisted messages and conversation events over WebSocket.
- Applies versioned SQL migrations at startup in Docker.

## What the server does not do

- No content cryptography: it does not decrypt, parse, or verify message
  ciphertext, sender-key packages, group metadata, or file bytes.
- No private keys, no plaintext, no key verification.
- No delivery receipts, read receipts, presence, typing indicators, push
  notifications, multi-device support, rate limiting, or CORS.
- No cross-instance realtime fan-out. WebSocket sessions live in one JVM.

## Quick start

Prerequisites: JDK 21 and PostgreSQL 16+.

```powershell
Copy-Item .env.example .env
# set KIWI_DB_PASSWORD and KIWI_JWT_SECRET (32+ UTF-8 bytes)
.\gradlew.bat migrate
.\gradlew.bat run
curl.exe -i http://localhost:8080/api/health
```

Docker Compose starts PostgreSQL and the server together:

```powershell
Copy-Item .env.example .env
# set KIWI_DB_PASSWORD and KIWI_JWT_SECRET
docker compose up --build -d
curl.exe -i http://localhost:8080/api/health
```

See [Deployment](deployment.md) for standalone image usage, volumes, and
shutdown behavior.

## Source of truth

The current code and migrations define behavior. `expected_flow.md` and
`docs/superpowers/` describe the design and rebuild plan that produced the
current implementation; treat them as historical design material.
