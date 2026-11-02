# Configuration

Configuration is read at startup by `AppConfig`. A local `.env` file in the
working directory is loaded with dotenv-java; real process environment variables
take precedence. Missing required values stop the process with exit code 1 and a
logged validation error.

## Environment variables

| Variable | Required | Default | Meaning |
|---|---|---|---|
| `KIWI_PORT` | No | `8080` | HTTP port. Range 0-65535. |
| `KIWI_DB_URL` | No | `jdbc:postgresql://localhost:5432/mydb` | JDBC URL. |
| `KIWI_DB_USER` | No | `postgres` | Database user. |
| `KIWI_DB_PASSWORD` | Yes | none | Database password. Must be non-blank. |
| `KIWI_JWT_SECRET` | Yes | none | HS256 signing secret. Minimum 32 UTF-8 bytes. |
| `KIWI_TOKEN_TTL_MIN` | No | `1440` | Access-token and session lifetime in minutes. Must be positive. |
| `KIWI_UPLOAD_DIR` | No | `./uploads` | Root for encrypted file blobs. `files/` is created below it. |
| `KIWI_HOST_PORT` | No | `8080` | Host port published by `compose.yaml`. Not read by the server. |
| `KIWI_MIGRATE_ATTEMPTS` | No | `30` | Docker entrypoint migration attempts before giving up. |
| `KIWI_MIGRATE_SECONDS` | No | `2` | Docker entrypoint delay between migration attempts, in seconds. |

## Docker Compose variables

`compose.yaml` reads `KIWI_DB_PASSWORD` and `KIWI_JWT_SECRET` from `.env` or the
shell and passes them to both PostgreSQL and the server. It sets the internal
database URL to `jdbc:postgresql://db:5432/kiwi`, the database name to `kiwi`,
and the database user to `kiwi`. A `KIWI_DB_URL` in `.env` is ignored by
Compose.

The server container always listens on `8080`; `KIWI_HOST_PORT` controls only the
published host port.

## Fixed limits

These are code constants, not environment variables.

| Limit | Value |
|---|---|
| JSON request body | 1,048,576 bytes |
| Message ciphertext | 1,000,000 characters |
| Message IV | 64 characters |
| `clientMsgId` | 1-64 characters |
| Encrypted group metadata | 1,000,000 characters |
| Public key field | 16,384 characters |
| Username | 3-100 Unicode code points |
| Password | 8-72 UTF-8 bytes |
| File upload | 26,214,400 bytes (25 MiB) |
| Delivery-token lifetime | 10 minutes |
| Page size | default 100, maximum 1000 |
| WebSocket idle timeout | 60 seconds |
| WebSocket text message | 1,048,576 bytes |
| Jetty stop timeout | 5 seconds |

## Related docs

- [Deployment](deployment.md) for running the server and container.
- [Database](database.md) for migration behavior.
- [Security](security.md) for authentication decisions.
