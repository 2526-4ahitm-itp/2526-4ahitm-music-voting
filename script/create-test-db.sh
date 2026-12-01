#!/usr/bin/env sh
# Creates the test database `musicvoting_test` in an EXISTING local PostgreSQL volume.
#
# Why: `./mvnw test` uses musicvoting_test (see %test datasource in application.properties)
# so tests never touch the dev database `musicvoting`. A fresh volume gets the test DB from
# musicvoting/backend/init-test-db.sh, but PostgreSQL skips init scripts once a volume
# exists, so existing volumes need this script once.
#
# Idempotent: safe to run again. The DB is only created if missing and setup.sql is only
# loaded if the schema is still empty (setup.sql uses plain CREATE TABLE and would fail
# on a second run).
set -eu

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
COMPOSE_FILE="$ROOT_DIR/musicvoting/docker-compose.yaml"
SCHEMA_FILE="$ROOT_DIR/musicvoting/backend/setup.sql"
TEST_DB=musicvoting_test
DB_USER=musicvoting

# All psql calls go through the running compose service, so no local psql install is needed.
# -T: no TTY, otherwise piping setup.sql via stdin does not work.
psql_in_db() {
  docker compose -f "$COMPOSE_FILE" exec -T db psql -v ON_ERROR_STOP=1 -U "$DB_USER" "$@"
}

if ! docker compose -f "$COMPOSE_FILE" exec -T db pg_isready -U "$DB_USER" >/dev/null 2>&1; then
  echo "PostgreSQL is not running. Start it first: cd musicvoting && docker compose up -d" >&2
  exit 1
fi

# CREATE DATABASE has no IF NOT EXISTS, so check pg_database first.
exists="$(psql_in_db -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname = '$TEST_DB'")"
if [ "$exists" = "1" ]; then
  echo "Database $TEST_DB already exists."
else
  echo "Creating database $TEST_DB ..."
  psql_in_db -d postgres -c "CREATE DATABASE $TEST_DB OWNER $DB_USER;"
fi

# The `party` table is the first table in setup.sql; if it exists the schema was loaded.
has_schema="$(psql_in_db -d "$TEST_DB" -tAc "SELECT 1 FROM information_schema.tables WHERE table_schema = 'public' AND table_name = 'party'")"
if [ "$has_schema" = "1" ]; then
  echo "Schema already present in $TEST_DB, setup.sql not loaded again."
else
  echo "Loading setup.sql into $TEST_DB ..."
  psql_in_db -d "$TEST_DB" < "$SCHEMA_FILE"
fi

echo "Test database $TEST_DB is ready."
