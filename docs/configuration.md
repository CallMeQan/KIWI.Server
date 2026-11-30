# Configuration

The server reads its settings from environment variables. For local use you
can put them in a `.env` file in the folder where you start the server.

## How settings are loaded

- The server loads `.env` first (dotenv-java), then reads each variable.
- A real environment variable has priority over the same name in `.env`.
- The `.env` file **must exist**. An empty file is fine.
- A value that is empty or only spaces counts as "not set".
- On any problem the server prints `Invalid KIWI configuration:` with one line
  per problem and exits with code 1. It never starts with a half-valid config.

`.env` is ignored by Git. Never commit it. `.env.example` is the template.

## Variables

| Variable | Required | Default | Meaning |
|---|---|---|---|
| `KIWI_PORT` | No | `8080` | HTTP and WebSocket port. Must be a whole number from 0 to 65535. |
| `KIWI_DB_URL` | No | `jdbc:postgresql://localhost:5432/mydb` | JDBC URL of PostgreSQL. |
| `KIWI_DB_USER` | No | `postgres` | Database user. |
| `KIWI_DB_PASSWORD` | **Yes** | none | Database password. |
| `KIWI_JWT_SECRET` | **Yes** | none | Key that signs login tokens. At least 32 bytes (UTF-8). |
| `KIWI_TOKEN_TTL_MIN` | No | `1440` | How long a login token lives, in minutes (1440 = 24 hours). Must be above 0. |
| `KIWI_UPLOAD_DIR` | No | `./uploads` | Folder for encrypted files. The server makes `files/` inside it. |

Notes:

- `.env.example` sets `KIWI_PORT=8081`. The code default is `8080`. The Docker
  image and `compose.yaml` use `8081`.
- Port `0` asks the system for a free port. This is used by tests.
- A new `KIWI_JWT_SECRET` makes every existing token invalid. Everyone has to
  log in again.
- Keep the secret random and private. Do not reuse the example value.

### Docker and Compose only

| Variable | Default | Meaning |
|---|---|---|
| `KIWI_HOST_PORT` | `8081` | Port on your computer that Compose maps to the container. Read by Compose, not by the server. |
| `KIWI_MIGRATE_ATTEMPTS` | `30` | How many times the entrypoint tries to reach the database. |
| `KIWI_MIGRATE_SECONDS` | `2` | Seconds to wait between those tries. |

Compose sets these for the `server` container itself, so values in `.env` for
them are ignored: `KIWI_PORT=8081`, `KIWI_DB_URL=jdbc:postgresql://db:5432/kiwi`,
`KIWI_DB_USER=kiwi`, and `KIWI_UPLOAD_DIR=/app/uploads`. Compose does read
`KIWI_DB_PASSWORD`, `KIWI_JWT_SECRET`, `KIWI_TOKEN_TTL_MIN`, and
`KIWI_HOST_PORT` from `.env`.

### Test only

| Variable | Meaning |
|---|---|
| `KIWI_TEST_DB_URL` | JDBC URL of the test database |
| `KIWI_TEST_DB_USER` | Test database user |
| `KIWI_TEST_DB_PASSWORD` | Test database password |

If these are not all set, database tests are skipped. See [Setup](setup.md).

## Example `.env`

```dotenv
KIWI_PORT=8081
KIWI_DB_URL=jdbc:postgresql://localhost:5432/mydb
KIWI_DB_USER=postgres
KIWI_DB_PASSWORD=change-me
KIWI_JWT_SECRET=change-me-to-a-32-byte-secret-0000
KIWI_TOKEN_TTL_MIN=1440
KIWI_UPLOAD_DIR=uploads
KIWI_HOST_PORT=8081
```

## Fixed values (cannot be changed by settings)

These limits are written in the code. To change one, change the code.

| Value | Setting | Where |
|---|---|---|
| Max file size | 25 MiB (26,214,400 bytes) | `AppConfig.MAX_FILE_BYTES`, also a database check |
| Upload token life | 10 minutes | `AppConfig.DELIVERY_TOKEN_TTL_MIN` |
| Invite code life | default 1440 min, up to 43,200 min (30 days) | `AppConfig` |
| JSON request body | 1 MiB (1,048,576 bytes) | `BaseServlet` |
| WebSocket text message | 1 MiB | `Main` |
| WebSocket idle timeout | 60 seconds | `Main` |
| `ciphertext` length | 1,000,000 characters | `MessageServiceImpl` |
| `iv` length | 64 characters | `MessageServiceImpl` |
| `clientMsgId` length | 1 to 64 characters | `MessageServiceImpl` |
| `encryptedMeta` length | 1,000,000 characters | `ConversationServiceImpl` |
| Public key length | 16,384 characters each | `KeyValidator` |
| Username | 3 to 100 characters | `AuthValidator` |
| Password | 8 to 72 bytes (UTF-8) | `AuthValidator` |
| BCrypt cost | 12 | `BCryptPasswordHasher` |
| Page size | default 100, max 1000 | `MessageServlet`, `SyncServlet` |
| JWT issuer | `kiwi-server` | `Main` |
| Graceful stop time | 5 seconds | `Main` |

## Logging

Logging is set in `src/main/resources/logback.xml`. It writes to the console.
The `com.kiwi` loggers are at `DEBUG` and everything else is at `INFO`.
The server does not log passwords, tokens, ciphertext, keys, or invite codes.
See [Security](security.md).
