# Development

## Code layout

| Path | Contents |
|---|---|
| `src/main/java/com/kiwi/server/Main.java` | Composition root and Jetty wiring |
| `auth/` | Registration, login, JWT, sessions, filter |
| `http/` | Servlet controllers and base request handling |
| `ws/` | WebSocket servlet, connection, registry, envelopes in `dto/` |
| `service/` | Business rules and transaction orchestration |
| `dao/` | SQL and row mapping |
| `model/` | Domain objects |
| `dto/` | Request/response records and classes |
| `view/` | Entity-to-DTO mappers |
| `delivery/` | Single-use upload tokens |
| `config/` | Environment, JDBC helper, migration runner |
| `exception/` | API exceptions and error writer |
| `util/` | JSON, HTTP, JDBC, file, number helpers |
| `db/migration/` | Versioned SQL |
| `src/test/java/` | Unit and integration suites |
| `docs/` | This documentation |

## Patterns

- DAOs and services are interfaces plus `Impl`.
- `Main` is the only composition root. Wiring stays visible there.
- Controllers extend `BaseServlet` and implement `handleRequest`.
- Expected failures throw `ApiException` subclasses; `GlobalExceptionHandler`
  writes the JSON envelope.
- Responses are DTOs; entities are never serialized directly.
- SQL uses `PreparedStatement`; there is no ORM.
- Multi-step service operations use `Database.inTransaction`.
- Sending locks the conversation row before validation and insertion.
- Realtime publication happens after commit and is best-effort.

## Add an HTTP endpoint

1. Add a request DTO under `dto/` and a response DTO if needed.
2. Add a service interface method and implementation.
3. Add a DAO method if new SQL is needed.
4. Extend the relevant servlet or add a new servlet under `http/`.
5. Register the route in `Main`.
6. Add a `view` mapper if the response shape differs from the entity.
7. Add tests. Database-backed tests go under `src/test/java` and skip without
   `KIWI_TEST_DB_*`.

## Add a migration

1. Create `db/migration/V<next>__<description>.sql`.
2. Never edit an applied file; the checksum guard rejects it.
3. Apply with `.\gradlew.bat migrate`.
4. Update the schema docs and tests.

Destructive migrations are acceptable only because this is a dev-only course
project. `V2` already resets user data. Do not assume that is acceptable in a
real deployment.

## Constraints

- Do not import content cryptography in `service`, `http`, `dao`, `delivery`,
  `view`, or `ws`.
- Treat `ciphertext`, `iv`, `encryptedMeta`, public keys, and file bytes as
  opaque.
- Derive sender identity from the session, never from request fields.
- Enforce membership and ownership in the service layer.
- Keep logs free of passwords, JWTs, ciphertext, IVs, keys, and raw tokens.
- Keep one active session per user.
- Keep WebSocket fan-out single-instance unless you add a shared event bus.

## Build and quality

- Java 25 toolchain, UTF-8 source encoding.
- Compiler warnings enabled with `-Xlint:all,-serial`.
- JUnit 5.
- No formatter or linter is configured.

Commands:

```powershell
.\gradlew.bat compileJava
.\gradlew.bat test
.\gradlew.bat installDist
.\gradlew.bat war
```

## Documentation rules

- `README.md` is the quick reference.
- `docs/` is the detailed reference.
- `docs/superpowers/` holds historical design and plan documents. They are not
  the current contract.
- Update docs when behavior, limits, routes, envelopes, or schema changes.
- Keep examples executable and JSON valid.

## Related

- [Architecture](architecture.md)
- [Testing](testing.md)
- [Security](security.md)
