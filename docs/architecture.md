# Architecture

KIWI Server is one Java process. It serves the HTTP API and the WebSocket on
the same port, and it talks to one PostgreSQL database and one folder on disk.

```text
Client ──HTTP /api/*──►  Jetty ─► AuthFilter ─► Servlet ─► Service ─► DAO ─► PostgreSQL
Client ◄──WebSocket /ws─►  Jetty ─► ChatWebSocket ─► Service            └─► uploads/ folder
                                         ▲
Service ──events (after commit)──► WsSessionRegistry ──push──► connected clients
```

## Layers

The code follows the rules in [`CODING_STYLE.md`](../CODING_STYLE.md).
Calls go down only: controller → service → DAO → model.

| Layer | Package | Job |
|---|---|---|
| Controllers | `http`, `ws` | Read the request, check its shape, call a service, write the answer. No business rules and no SQL. |
| Services | `service` (and `service.auth`, `service.delivery`, `service.invite`) | Business rules and transactions. They know nothing about HTTP or WebSocket frames. |
| DAOs | `dao` | SQL only. Each DAO is an interface plus an `...Impl` class. |
| Models | `model` | Plain objects that match the tables. |
| DTOs | `dto.request`, `dto.response`, `dto.mapper` | The JSON shapes of the API. Mappers turn models into responses, so password hashes and other internal fields never leave the server. |
| Config | `config` | `AppConfig` (settings), `Database` (connections and transactions), `SchemaInitializer`. |
| Errors | `exception` | `ApiException` subclasses carry an HTTP status. `DataAccessException` wraps SQL errors. |
| Helpers | `util` | `JsonUtil`, `HttpUtil`, `JdbcUtil`, `FileUtil`. |

## Start-up (`Main`)

1. `AppConfig.fromEnv()` reads and checks all settings. On error: log and exit 1.
2. `Main` creates `<KIWI_UPLOAD_DIR>/files` if it is missing.
3. It builds the DAOs, then the services, then the servlets. All wiring is plain
   constructor code in `Main`. There is no dependency-injection framework.
4. It registers the filter and servlets (table below) and the WebSocket.
5. `server.start()` begins to listen. On stop, the server closes all WebSockets
   first, then waits up to 5 seconds for requests to finish.

`Main` does **not** create database tables. Use `SchemaInitializer`
(`gradlew migrate`, or the Docker entrypoint). See [Setup](setup.md).

## Routes

| URL pattern | Class | Notes |
|---|---|---|
| `/api/*` (filter) | `AuthFilter` | Checks the bearer token on every route except the public ones. |
| `/api/auth/*` | `AuthServlet` | register, login, logout, me |
| `/api/users/*` | `UserServlet` | search |
| `/api/keys/*` | `KeyBundleServlet` | key bundles |
| `/api/conversations/*` | `ConversationServlet` | conversations, members, invites |
| `/api/messages/*` | `MessageServlet` | send and read history |
| `/api/sync` | `SyncServlet` | global sync |
| `/api/files/*` | `FileServlet` | upload token, upload, download |
| `/api/health` | `HealthServlet` | liveness |
| `/ws` | `WsServlet` | WebSocket upgrade (plain HTTP gets `426`) |
| `/*` | `NotFoundServlet` | JSON `404` for anything else |

All servlets extend `BaseServlet`. It catches every exception and passes it to
`GlobalExceptionHandler`, which writes the standard error JSON. Known errors
(`ApiException`) keep their status. Anything else becomes `500` with the text
"Internal server error" and the real error goes to the log only.

## Authentication flow

1. `AuthFilter` reads `Authorization: Bearer <jwt>`.
2. `AuthService.authenticate` checks the JWT (signature, issuer, expiry) and then
   checks the database: the session in the token must be active (not revoked,
   not expired) and the user must not be deleted.
3. The filter puts `authUserId`, `authUsername`, and `authSessionId` on the
   request. Servlets read the user id with `requireUserId`. A client can never
   choose its own user id.

## Database access

- `Database` opens a new JDBC connection with `DriverManager` for each call.
  There is **no connection pool**.
- `database.inTransaction(work)` opens one connection, turns off auto-commit,
  and binds the connection to the current thread. Every DAO call inside the
  block then uses the same connection. It commits when the block ends, and rolls
  back on any error. Nested calls join the open transaction.
- Services lock rows with `SELECT ... FOR UPDATE` to avoid race conditions:
  - the conversation row, for any change to members, epoch, invites, or a send;
  - both user rows (lower id first), when a direct conversation is created.
- Unique indexes are a second safety net. Examples: one direct conversation per
  user pair, one active invite per group, one active session per user, and no
  duplicate message for the same `clientMsgId`.

## Realtime events

Services never touch WebSocket code. They call three small interfaces:

| Interface | Used for |
|---|---|
| `MessageEventPublisher` | a new message was saved |
| `ConversationEventPublisher` | a conversation was created, changed, removed, or deleted |
| `AuthSessionListener` | a login session was revoked |

`WsSessionRegistry` implements all three. It keeps the open sockets by user id
and by session id. Rules:

- **Save first, push second.** Events are sent only after the transaction
  commits. A failed push is logged and never undoes the save.
- A scheduled task closes each socket when its login token expires.
- When a session is revoked (logout or a newer login), its sockets are closed.
- Each socket has a send lock so frames are never mixed.

See [WebSocket](websocket.md) for the message formats.

## File storage

- The encrypted bytes go to `<KIWI_UPLOAD_DIR>/files/<random-uuid>.bin`.
- The table `file_attachments` keeps the relative path and the size.
- An upload is written to a temporary file first and then moved into place.
  If the database insert fails, the file is deleted again.
- A download checks that the path stays inside the upload folder, has no
  symbolic links, and that the size on disk matches the database.

## Concurrency and limits

- Jetty handles each request on its own thread.
- WebSocket and HTTP share the same services and the same database.
- State that lives only in memory is the WebSocket registry. Because of that,
  **only one server process can run at a time** if you want realtime pushes to
  reach everyone. History and sync through HTTP always work, because they read
  from the database.

## Tests

Tests live in `src/test/java/com/kiwi/server`.

- Unit tests: validators, hashers, JWT, mappers, enums, file helpers, the
  WebSocket registry.
- Integration tests: start a real server and PostgreSQL, then call the HTTP API
  and the WebSocket. They are skipped without `KIWI_TEST_DB_*`.
- `SecurityInvariantTest` reads the source files and fails if the services,
  controllers, or DAOs use content-crypto classes (`Cipher`, `Signature`,
  `KeyFactory`, Base64 decoding). `MessageDigest` is allowed only in
  `TokenHasher` and `InviteCodeGenerator`.
