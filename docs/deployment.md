# Deployment

## Local prerequisites

- JDK 25.
- PostgreSQL 16 or newer.
- Gradle wrapper included in the repository.

## Local run

```powershell
Copy-Item .env.example .env
# edit: KIWI_DB_PASSWORD, KIWI_JWT_SECRET
.\gradlew.bat migrate
.\gradlew.bat run
```

The server listens on `KIWI_PORT` (default `8080`). The upload directory is
created below `KIWI_UPLOAD_DIR` (default `./uploads`).

Verify:

```powershell
curl.exe -i http://localhost:8080/api/health
```

Expected: `200` with `{"success":true,...,"data":{"status":"ok"}}`.

## Build tasks

| Task | Purpose |
|---|---|
| `.\gradlew.bat run` | Run the server in place |
| `.\gradlew.bat test` | Run tests |
| `.\gradlew.bat migrate` | Apply SQL migrations |
| `.\gradlew.bat installDist` | Create `build/install/kiwi-server` |
| `.\gradlew.bat war` | Build the WAR artifact |
| `.\gradlew.bat build` | Build and test |

## Docker image

Build:

```powershell
docker build -t kiwi-server .
```

Run against an existing PostgreSQL:

```powershell
docker run --rm -p 8080:8080 `
  -e KIWI_DB_URL=jdbc:postgresql://<host>:5432/mydb `
  -e KIWI_DB_USER=postgres `
  -e KIWI_DB_PASSWORD=<password> `
  -e KIWI_JWT_SECRET=<at-least-32-bytes> `
  -e KIWI_UPLOAD_DIR=/app/uploads `
  -v kiwi-uploads:/app/uploads `
  kiwi-server
```

Image details:

- Build stage: `gradle:9.7.1-jdk25-alpine`, Gradle cache mount, `installDist`.
- Runtime stage: `eclipse-temurin:25-jre-alpine`.
- Runs as non-root user `kiwi`.
- Working directory `/app`; application under `/app/kiwi-server`.
- Migrations baked at `/app/kiwi-server/db/migration`.
- Upload volume `/app/uploads`.
- Exposed port `8080`.
- Healthcheck: `wget --spider http://127.0.0.1:${KIWI_PORT:-8080}/api/health`.
- Entrypoint retries migrations, then `exec`s the server so SIGTERM reaches the
  JVM.

## Docker Compose

```powershell
Copy-Item .env.example .env
# set KIWI_DB_PASSWORD and KIWI_JWT_SECRET
docker compose up --build -d
docker compose ps
docker compose logs -f server
```

Stop:

```powershell
docker compose down
```

Stop and delete data volumes:

```powershell
docker compose down -v
```

`down -v` permanently deletes the database and upload volumes. Use it only when
a full reset is intended.

### Compose topology

| Service | Image | Purpose |
|---|---|---|
| `db` | `postgres:16-alpine` | Database, healthchecked with `pg_isready` |
| `server` | built from `Dockerfile` | KIWI server |

Compose sets:

```text
POSTGRES_DB=kiwi
POSTGRES_USER=kiwi
POSTGRES_PASSWORD=${KIWI_DB_PASSWORD}
KIWI_DB_URL=jdbc:postgresql://db:5432/kiwi
KIWI_DB_USER=kiwi
KIWI_DB_PASSWORD=${KIWI_DB_PASSWORD}
KIWI_JWT_SECRET=${KIWI_JWT_SECRET}
KIWI_TOKEN_TTL_MIN=${KIWI_TOKEN_TTL_MIN:-1440}
KIWI_UPLOAD_DIR=/app/uploads
```

Published host port: `${KIWI_HOST_PORT:-8080}:8080`.

A `KIWI_DB_URL` in `.env` is ignored by Compose.

### Volumes

| Volume | Mount | Contents |
|---|---|---|
| `kiwi-db` | `/var/lib/postgresql/data` | PostgreSQL data |
| `kiwi-uploads` | `/app/uploads` | Encrypted file blobs |

### Startup order

1. Compose starts PostgreSQL and waits for its healthcheck.
2. The server entrypoint runs `SchemaMigrator` against the database.
3. On success it starts Jetty.
4. The container healthcheck probes `/api/health`.

Migration retry defaults: 30 attempts, 2 seconds apart. Override with
`KIWI_MIGRATE_ATTEMPTS` and `KIWI_MIGRATE_SECONDS`.

## Production notes

- Terminate TLS in front of the server; the app serves plain HTTP.
- The WebSocket registry is in memory. Run one application instance unless a
  cross-instance event bus is added.
- Back up PostgreSQL and `/app/uploads` together.
- Provide `KIWI_DB_PASSWORD` and `KIWI_JWT_SECRET` through a secret manager, not
  a committed `.env` file.
- The health endpoint proves liveness, not database readiness. Watch migration
  and connection errors in logs.

## Related

- [Configuration](configuration.md)
- [Runbook](runbook.md)
- [Database](database.md)
