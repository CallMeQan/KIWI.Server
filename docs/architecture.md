# Architecture

## Context

KIWI is a university E2EE messenger project. Clients encrypt message content,
files, group metadata, and sender-key packages. The server is a blind relay: it
authenticates the sender, checks membership and group epoch, persists opaque
bytes, and routes them to the right users.

## Goals

- Correct routing for direct and group conversations.
- Server-derived sender identity; content stays sealed.
- Recipient-only delivery for `SENDER_KEY` packages.
- Owner-controlled group membership (direct add or invite code) with an epoch
  that drives client re-keying.
- A durable per-conversation history and a global sync stream with a
  client-owned cursor.
- Plain JDBC and explicit SQL, with no ORM.
- Simple enough to explain and test for a course project.

## Non-goals

Client cryptography, key verification UI, multi-device support, push
notifications, presence, typing, read or delivery receipts, rate limiting,
CORS, cleanup scheduling, and CI pipelines are out of scope.

## Stack

| Layer | Choice |
|---|---|
| Language | Java 21 |
| HTTP/WebSocket | Jetty 12 ee10, Jakarta Servlet 6, native WebSocket |
| Build | Gradle 8.10 (Groovy), `application` and `war` plugins |
| Database | PostgreSQL 16+, plain JDBC `PreparedStatement` |
| JSON | Gson |
| Auth | BCrypt (cost 12), HS256 JWT, server-side session table |
| Logging | SLF4J + Logback |

## Runtime topology

```mermaid
flowchart LR
    C[Client] -->|HTTP /api/*| F[AuthFilter]
    C -->|WebSocket /ws?token=| W[WsServlet]
    F --> S[Servlets]
    W --> R[WsSessionRegistry]
    S --> SV[Services]
    R --> SV
    SV --> D[DAOs]
    D --> P[(PostgreSQL)]
    SV --> FS[(uploadDir/files)]
    SV --> R
```

The process is one embedded Jetty server. `Main` is the composition root: it
creates the database, DAOs, services, servlets, WebSocket container, and the
in-memory session registry. There is no external servlet container and no
dependency injection framework.

## Layers

| Package | Responsibility |
|---|---|
| `config` | Environment parsing, JDBC connections/transactions, migration runner |
| `http` | Servlet controllers and shared request/response handling |
| `ws` | WebSocket upgrade, session registry, realtime envelopes |
| `auth` | Registration, login, JWT parsing, session validation, request filter |
| `service` | Business rules, transactions, validation, event publication |
| `dao` | SQL and row mapping behind interfaces |
| `model` | Domain objects |
| `dto` | Request and response shapes |
| `view` | Entity-to-DTO mapping |
| `delivery` | Single-use upload tokens |
| `util` | JSON, HTTP, JDBC, file, and number helpers |
| `exception` | Status-bearing API exceptions and the uniform error writer |

DAOs and services are always interface + `Impl`. `Main` is the only composition
root. This is deliberate OOP evidence for the course and keeps wiring visible.

## Request flow

1. Jetty routes the request to a servlet.
2. `AuthFilter` allows public routes or validates `Authorization: Bearer <jwt>`.
3. The filter stores `userId`, `username`, and `sessionId` as request attributes.
4. The servlet validates method and JSON, then calls a service.
5. The service runs validation and one or more database transactions.
6. The servlet maps the result to a DTO and writes the standard envelope.
7. Any expected exception is converted by `GlobalExceptionHandler` to the same
   envelope with the exception's status code.

Public routes are `GET /api/health`, `POST /api/auth/register`,
`POST /api/auth/login`, and exactly `POST /api/files` (which authenticates with a
delivery token instead of a JWT). `OPTIONS` bypasses authentication, but the
server does not add CORS headers.

## Message send flow

```mermaid
sequenceDiagram
    participant C as Client
    participant H as MessageServlet / ChatWebSocket
    participant S as MessageServiceImpl
    participant DB as PostgreSQL
    participant R as WsSessionRegistry
    C->>H: conversationId, ciphertext, iv, type, clientMsgId, epoch?, recipientId?
    H->>S: send(senderId, command)
    S->>DB: lock conversation, check membership, epoch, recipient
    S->>DB: insert message if absent; advance last_msg_id
    DB-->>S: new or duplicate message
    S-->>H: SendResult(message, duplicate)
    H-->>C: ACK / 201 (no body push on duplicate)
    S->>R: messageCreated(...)
    R-->>C: MESSAGE to allowed recipients
```

Key properties:

- The sender is the authenticated user, never a request field.
- The conversation row is locked for the whole send transaction. `last_msg_id`
  advances in the same transaction as the message insert.
- Duplicate `clientMsgId` for the same `(conversation, sender, recipient)` returns
  the original message with `duplicate: true` and does not repush.
- Persistence commits before any best-effort WebSocket push.
- A failed push is logged and does not roll back the stored message.

## Conversation and epoch model

- Direct conversations are unique pairs `(lowUserId, highUserId)`.
- Groups start with the creator as `OWNER`, epoch `0`, and one member.
- Adding a member, kicking a member, or a non-final leave bumps `epoch` by one
  in the same transaction as the membership change.
- Group messages carry client-supplied `epoch`; the server accepts
  `0 <= epoch <= conversations.epoch` and rejects future epochs with `409`.
- Direct messages ignore and store a null epoch.
- A new member's `history_floor_msg_id` is set to the conversation's current
  `last_msg_id`, so pre-join history is not readable.
- The owner can leave only when they are the last member; that final leave hard
  deletes the group. A non-final owner leave is forbidden.

## Sync model

`GET /api/sync` reads one ordered stream across every conversation the caller
belongs to, ordered by global `message_id`. It applies the per-conversation
history floor and returns `SENDER_KEY` rows only when `recipient_id` is the
caller. `since` is an exclusive client-owned cursor; the server never advances
it. `nextCursor` equals the last returned `messageId`, and `hasMore` reports
whether another page exists.

The per-conversation read `GET /api/messages/{conversationId}` uses the same
recipient filter and history floor but does not affect sync state.

## Realtime model

`WsSessionRegistry` keeps live sockets indexed by user and by session. It
implements three publisher interfaces:

- `MessageEventPublisher` for message pushes.
- `ConversationEventPublisher` for membership and deletion events.
- `AuthSessionListener` for closing sockets when a session is revoked.

The registry is in-memory. Running multiple server instances would split the
socket population, so realtime fan-out is correct only for a single instance.
HTTP history and sync remain the recovery path after reconnect.

## Key design decisions

| Decision | Why |
|---|---|
| Blind relay | Server cannot leak content it never sees. |
| Server-derived sender | Prevents impersonation in the stored metadata. |
| Recipient-tagged `SENDER_KEY` | Sender keys must reach one member, not the whole group. |
| Group epoch | Gives clients a clear membership-change signal for re-keying. |
| Client-owned sync cursor | Server never hides messages the client has not durably stored. |
| Per-conversation history floor | New members cannot fetch ciphertext they cannot decrypt. |
| One active session per user | Simple MVP device model; re-login closes the old socket. |
| Unlinked delivery tokens | File uploads do not reveal the uploader. |
| No ORM | Course requirement; SQL stays visible and reviewable. |
| In-memory WebSocket registry | Simple and fast for a single instance; documented scaling limit. |
| Destructive V2 migration | Dev-only project; old key material and message identity were incompatible. |
