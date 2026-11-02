#!/bin/sh
# KIWI server entrypoint: wait for PostgreSQL, apply versioned migrations,
# then exec the server (so SIGTERM reaches the JVM and Jetty stops cleanly).
set -u

APP_DIR=/app/kiwi-server
CLASSPATH="$APP_DIR/lib/*"
MIGRATOR=com.kiwi.server.config.SchemaMigrator
MAX_ATTEMPTS=${KIWI_MIGRATE_ATTEMPTS:-30}
WAIT_SECONDS=${KIWI_MIGRATE_SECONDS:-2}

attempt=0
until java -cp "$CLASSPATH" "$MIGRATOR" --dir "$APP_DIR/db/migration"; do
    attempt=$((attempt + 1))
    if [ "$attempt" -ge "$MAX_ATTEMPTS" ]; then
        echo "KIWI: migration failed after $attempt attempts, giving up" >&2
        exit 1
    fi
    echo "KIWI: database not ready (attempt $attempt/$MAX_ATTEMPTS), retrying in ${WAIT_SECONDS}s" >&2
    sleep "$WAIT_SECONDS"
done

echo "KIWI: schema up to date, starting server"
exec "$APP_DIR/bin/kiwi-server"
