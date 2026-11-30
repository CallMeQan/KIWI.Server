# KIWI Server Documentation

KIWI Server is the server half of an end-to-end encrypted (E2EE) messenger.
It checks who users are, keeps the list of who is in each conversation, stores
messages, and sends them to clients in real time.

The most important rule: **the server never reads message content.** It stores
and passes along text that is already encrypted ("ciphertext"). It never sees
plain text, private keys, or the contents of files.

## Start here

| I want to... | Read |
|---|---|
| Run the server | [Setup](setup.md) |
| Set environment variables | [Configuration](configuration.md) |
| Understand how the code is built | [Architecture](architecture.md) |
| Build a client against the HTTP API | [HTTP API](api/README.md) |
| Build realtime features | [WebSocket](websocket.md) |
| See the database tables | [Database](database.md) |
| Check what is protected and what is not | [Security](security.md) |
| See every feature in one list | [Feature catalog](features/README.md) |
| Learn how groups work | [Groups](features/groups.md) |
| Learn how messages, history and sync work | [Messaging and sync](features/messaging.md) |

## What the server does

- **Accounts.** Register with a username, a password, and two public keys.
  Log in, log out, and read your own account.
- **One session per user.** A new login ends the older one, and its WebSocket
  is closed.
- **Public keys.** Store each user's two public keys. Any signed-in user can
  read them.
- **User search.** Find a user by exact username.
- **Conversations.** Direct (1:1) chats and groups. Groups have one owner who
  can add members, make invite codes, kick people, change the group info, and
  delete the group.
- **Messages.** Store and relay `TEXT`, `FILE_KEY`, and `SENDER_KEY` messages.
  Repeated sends of the same message are safe (no duplicates).
- **Group epoch.** A counter that goes up each time the member list changes.
  Messages from a future epoch are rejected.
- **History and sync.** Read the history of one conversation, or sync all
  conversations with one cursor that the client controls.
- **Files.** Store encrypted file blobs (up to 25 MiB). Uploads need a
  single-use token.
- **Realtime.** Push new messages and conversation changes over WebSocket,
  after they are saved.

## What the server does not do

- It does not encrypt, decrypt, or check message content, group info, sender
  key packages, or file bytes.
- It has no delivery or read receipts, typing signals, online status, push
  notifications, or multi-device support.
- It has no rate limiting, no CORS headers, and no HTTPS. Put a reverse proxy in
  front of it for HTTPS.
- It does not delete old data by itself (expired sessions, used upload tokens,
  unused files).
- It cannot run as several copies. WebSocket connections live in the memory of
  one process.

## Quick start

You need JDK 25 and PostgreSQL 16 or newer. Full steps are in [Setup](setup.md).

```powershell
Copy-Item .env.example .env
# edit .env: set KIWI_DB_PASSWORD and KIWI_JWT_SECRET (at least 32 bytes)
.\gradlew.bat migrate
.\gradlew.bat run
curl.exe -i http://localhost:8081/api/health
```

Or with Docker (starts PostgreSQL and the server):

```powershell
Copy-Item .env.example .env
docker compose up --build
curl.exe -i http://localhost:8081/api/health
```

## Tech stack

| Part | Choice |
|---|---|
| Language | Java 25 |
| Build | Gradle (Groovy), wrapper included |
| HTTP and WebSocket | Jetty 12 (EE10 servlets, Jetty WebSocket) |
| Database | PostgreSQL, plain JDBC with `PreparedStatement` (no ORM, no pool) |
| JSON | Gson |
| Passwords | BCrypt (cost 12) |
| Tokens | JWT, HS256 (jjwt) |
| Config | `.env` file and environment variables (dotenv-java) |
| Logging | SLF4J and Logback (console) |
| Tests | JUnit 5 |

## Source of truth

If a document and the code disagree, the code and
[`schema.sql`](../src/main/resources/schema.sql) are right. Please fix the
document.
