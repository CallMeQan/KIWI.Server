# Runbook

## When to use this runbook

Starting, stopping, checking, backing up, or troubleshooting a KIWI deployment.

## Prerequisites

- JDK 21 for local runs, or Docker for container runs.
- PostgreSQL 16+.
- `KIWI_DB_PASSWORD` and `KIWI_JWT_SECRET` (32+ UTF-8 bytes).
- Network access to the database and the configured upload directory.

## Local startup

```powershell
.\gradlew.bat migrate
.\gradlew.bat run
```

Expected log lines include `Migrations applied=...`, `Server listening on ...`,
and `HTTP routes configured`.

## Docker startup

```powershell
docker compose up --build -d
docker compose ps
```

Healthy state: `db` reports `(healthy)` and `server` reports `Up ... (healthy)`.

## Health checks

```powershell
curl.exe -i http://localhost:8080/api/health
```

`200` means the HTTP process is alive. It does not prove database readiness.
Database failures appear in send, sync, file metadata, or migration logs.

## Stop and restart

Local: stop the Gradle process with Ctrl+C.

Docker:

```powershell
docker compose restart server
docker compose down
```

Server shutdown closes WebSockets, stops Jetty, and waits up to 5 seconds.

## Logs

```powershell
docker compose logs -f server
docker compose logs -f db
```

Local logs go to the console through Logback.

## Common failures

| Symptom | Cause | Action |
|---|---|---|
| Process exits 1 with `Invalid KIWI configuration` | Missing or invalid env | Set `KIWI_DB_PASSWORD` and a 32+ byte `KIWI_JWT_SECRET` |
| `Migration failed` or entrypoint gives up | Database down, wrong URL, wrong credentials, or checksum drift | Check `db` health, credentials, and `schema_migrations`; never edit applied files |
| `Address already in use` | Port `8080` or configured port is busy | Change `KIWI_PORT` or stop the other process |
| `401 Authentication required` | Missing, expired, or revoked bearer token | Log in again; check system clock and `KIWI_TOKEN_TTL_MIN` |
| WebSocket closes `1008` | Invalid token, revoked session, expired token, or server stop | Log in again; reconnect with the new token |
| `401 Invalid delivery token` | Upload token expired, used, or malformed | Mint a new token and retry once |
| `413 File is too large` | Upload exceeds 25 MiB | Send a smaller file or change the code limit and schema check |
| `404 File not found` | Metadata exists but blob is missing or size differs | Check the upload volume and `file_attachments.storage_path` |
| `409 Message epoch is ahead` | Client used a future group epoch | Refetch the conversation; use `epoch <= current` |
| `409 Already a member` | Duplicate add, including concurrent add | Treat as success and refresh the roster |
| `403 The owner cannot leave while other members remain` | Owner attempted non-final leave | Transfer is unsupported; delete the group or have others leave first |
| Health is `200` but sends fail | Database unavailable | Check PostgreSQL connectivity and credentials |
| Server healthy but realtime events missing | Multiple app instances, or push failed | Use one instance; HTTP sync recovers state |

## Migration failure

The Docker entrypoint retries for 30 attempts, 2 seconds apart by default. After
that it exits non-zero.

Checks:

```powershell
docker compose logs db
docker compose logs server
docker compose exec db psql -U kiwi -d kiwi -c "select version, description from schema_migrations order by version;"
```

Do not edit an applied migration. The migrator refuses checksum drift. Add a new
`V<next>__*.sql` file instead.

## Backup

For a consistent snapshot, stop the application container first. PostgreSQL can
stay running.

```powershell
docker compose stop server

# Database.
docker compose exec -T db pg_dump -U kiwi -d kiwi -Fc -f /tmp/kiwi.dump
docker compose cp db:/tmp/kiwi.dump ./kiwi.dump

# Uploads.
docker compose run --rm --entrypoint sh -v "${PWD}:/backup" server `
  -c "tar czf /backup/kiwi-uploads.tar.gz -C /app/uploads ."

docker compose start server
```

Back up the database and upload volume at the same time; file metadata and blobs
must stay consistent.

## Restore

Stop the server, restore the database, restore uploads, then start the server:

```powershell
docker compose stop server
docker compose cp ./kiwi.dump db:/tmp/kiwi.dump
docker compose exec -T db pg_restore -U kiwi -d kiwi --clean --if-exists /tmp/kiwi.dump
docker compose run --rm --entrypoint sh -v "${PWD}:/backup" server `
  -c "rm -rf /app/uploads/* && tar xzf /backup/kiwi-uploads.tar.gz -C /app/uploads"
docker compose start server
```

Verify `/api/health` and a database-backed request afterwards.

## Secret rotation

- Rotating `KIWI_JWT_SECRET` invalidates every JWT immediately. All users must
  log in again.
- Rotating the database password requires updating PostgreSQL and the server
  together, then restarting the server.
- Rotating delivery tokens is automatic; they expire after 10 minutes.

## Cleanup

No scheduler ships. Run maintenance during a quiet window:

```sql
DELETE FROM delivery_tokens
 WHERE expires_at < now() - interval '7 days';

DELETE FROM auth_sessions
 WHERE expires_at < now() - interval '7 days';
```

Orphan file review is manual; see [Database](database.md#cleanup). Do not delete
blobs blindly.

## Rollback

- Application only: deploy the previous image or commit. The schema is
  forward-compatible with this code only if migrations still match.
- Database: there are no down migrations. Restore a backup, or write a new
  forward migration. `V2` is destructive and cannot be undone in place.
- Never run `docker compose down -v` as part of a rollback; it deletes data.

## Scaling limit

WebSocket sessions and the realtime registry live in one JVM. Do not run multiple
server replicas behind a load balancer unless realtime fan-out is moved to a
shared bus. HTTP history and sync are safe across replicas; WebSocket events are
not.

## Escalation

Escalate to the project maintainer/team for schema corruption, data loss, or
security incidents. This course project has no on-call rotation.

## Related

- [Deployment](deployment.md)
- [Database](database.md)
- [Security](security.md)
