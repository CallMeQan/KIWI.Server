# Setup

This page shows how to run, build, and test the server.

## What you need

- **JDK 25.** Gradle is set to use a Java 25 toolchain.
- **PostgreSQL 16 or newer.** CI and Docker use PostgreSQL 16.
- **Docker** (optional), if you want to use `compose.yaml`.

You do not need to install Gradle. Use the wrapper: `gradlew.bat` on Windows or
`./gradlew` on Linux and macOS.

## Option 1: run on your computer

### 1. Make a database

Create an empty PostgreSQL database. The default settings expect a database
named `mydb` and a user named `postgres`. You can use other names and set them
in `.env`.

### 2. Create `.env`

```powershell
Copy-Item .env.example .env
```

Open `.env` and set at least these two values:

```dotenv
KIWI_DB_PASSWORD=your-database-password
KIWI_JWT_SECRET=a-long-random-secret-of-32-or-more-bytes
```

Check `KIWI_DB_URL` and `KIWI_DB_USER` too. All variables are explained in
[Configuration](configuration.md).

> A `.env` file must exist, even if it is empty. The server reads it at start.
> If you set every variable in the real environment instead, create an empty
> `.env` file (Docker and CI do this).

### 3. Create the tables

The server does **not** create tables when it starts. Run this once, and again
after you update the code (it is safe to repeat):

```powershell
.\gradlew.bat migrate
```

This runs [`schema.sql`](../src/main/resources/schema.sql) inside one
transaction. See [Database](database.md).

### 4. Start the server

```powershell
.\gradlew.bat run
```

The server logs `Server listening on ...`. If a setting is wrong, it prints the
list of problems and exits with code 1.

### 5. Check it works

```powershell
curl.exe -i http://localhost:8081/api/health
```

Expected answer: status `200` and this body:

```json
{"success":true,"message":null,"data":{"status":"ok"}}
```

The port is the value of `KIWI_PORT`. If you did not set it, the code default is
`8080`. The `.env.example` file sets `8081`.

## Option 2: Docker Compose

Compose starts two containers: `db` (PostgreSQL 16) and `server`.

```powershell
Copy-Item .env.example .env
# edit .env: set KIWI_DB_PASSWORD and KIWI_JWT_SECRET
docker compose up --build
curl.exe -i http://localhost:8081/api/health
```

What to know:

- The server container waits for the database, then runs the schema
  initializer, then starts the server. It tries up to 30 times, 2 seconds apart.
  Change this with `KIWI_MIGRATE_ATTEMPTS` and `KIWI_MIGRATE_SECONDS`.
- Compose always connects to `jdbc:postgresql://db:5432/kiwi` with user `kiwi`.
  A `KIWI_DB_URL` or `KIWI_DB_USER` in `.env` is ignored by Compose.
- The server listens on port `8081` inside the container. Compose publishes it
  on `KIWI_HOST_PORT` (default `8081`).
- Data is kept in two volumes: `kiwi-db` (database) and `kiwi-uploads`
  (encrypted files).
- Compose stops with an error if `KIWI_DB_PASSWORD` or `KIWI_JWT_SECRET` is not
  set.

### Run the image without Compose

```powershell
docker build -t kiwi-server .
docker run --rm -p 8081:8081 `
  -e KIWI_PORT=8081 `
  -e KIWI_DB_URL=jdbc:postgresql://<host>:5432/<database> `
  -e KIWI_DB_USER=<user> `
  -e KIWI_DB_PASSWORD=<password> `
  -e KIWI_JWT_SECRET=<at-least-32-bytes> `
  -v kiwi-uploads:/app/uploads `
  kiwi-server
```

About the image:

- It has two stages: a Gradle build, then a small Temurin 25 JRE image.
- It runs as the non-root user `kiwi`.
- Files go to `/app/uploads` (set by `KIWI_UPLOAD_DIR`).
- It has a health check on `GET /api/health` every 15 seconds.
- The entrypoint (`docker/entrypoint.sh`) runs the schema initializer before
  every start.

## Gradle tasks

| Command | What it does |
|---|---|
| `.\gradlew.bat run` | Start the server |
| `.\gradlew.bat migrate` | Apply `schema.sql` to the database |
| `.\gradlew.bat build` | Compile and run all tests |
| `.\gradlew.bat test` | Run tests only |
| `.\gradlew.bat installDist` | Build a start script in `build/install/kiwi-server` |

## Run the tests

Unit tests run without a database. Integration tests need PostgreSQL and are
**skipped** when these variables are missing.

1. Create an empty test database.
2. Create its tables (set `KIWI_DB_URL`, `KIWI_DB_USER`, and `KIWI_DB_PASSWORD`
   for the test database, then run `migrate`).
3. Set the test variables and run the tests:

```powershell
$env:KIWI_TEST_DB_URL="jdbc:postgresql://localhost:5432/kiwi_test"
$env:KIWI_TEST_DB_USER="kiwi"
$env:KIWI_TEST_DB_PASSWORD="<password>"
.\gradlew.bat cleanTest test
```

Use a separate database for tests. Integration tests write rows.

## Continuous integration

`.github/workflows/gradle.yml` runs on every push and pull request to `master`:

1. Starts a PostgreSQL 16 service.
2. Sets up JDK 25 (Temurin) and Gradle.
3. Creates an empty `.env` and runs `./gradlew migrate`.
4. Runs `./gradlew build`, with the `KIWI_TEST_DB_*` variables set, so the
   integration tests run.
5. Uploads the HTML test report.

## Common problems

| Problem | Cause and fix |
|---|---|
| `Invalid KIWI configuration` and exit code 1 | A required variable is missing or wrong. Read the list printed under the message. |
| Error about a missing `.env` file | Create the file, even an empty one. |
| `relation "users" does not exist` | Tables are missing. Run `.\gradlew.bat migrate`. |
| `Error create upload folder` | The server cannot write to `KIWI_UPLOAD_DIR`. Fix the path or permissions. |
| Port already in use | Change `KIWI_PORT` (or `KIWI_HOST_PORT` for Compose). |
| Integration tests are skipped | `KIWI_TEST_DB_URL`, `KIWI_TEST_DB_USER`, or `KIWI_TEST_DB_PASSWORD` is not set. |
