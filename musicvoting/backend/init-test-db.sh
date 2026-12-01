#!/usr/bin/env bash
# Creates the separate test database `musicvoting_test` on a FRESH PostgreSQL volume.
#
# Why: backend tests (`./mvnw test`) and the developer's `quarkus:dev` must not share
# data. The test profile (%test in application.properties) points at musicvoting_test,
# so tests can create and delete rows without touching the dev database `musicvoting`.
#
# The postgres image runs everything in /docker-entrypoint-initdb.d/ in alphabetical
# order, but ONLY when the data volume is empty. docker-compose.yaml mounts this file as
# `zz-init-test-db.sh` so it runs after setup.sql. For an already initialised volume use
# script/create-test-db.sh instead.
set -euo pipefail

TEST_DB=musicvoting_test
# setup.sql is mounted next to this script; reuse it so both databases get the same schema.
SCHEMA_FILE=/docker-entrypoint-initdb.d/setup.sql

# During init the server only listens on the local socket, so plain psql works.
# The database is owned by the app user so Quarkus can use it with the same credentials.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
  -c "CREATE DATABASE ${TEST_DB} OWNER ${POSTGRES_USER};"

# Load the schema as the app user, so the tables are owned by it as well.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$TEST_DB" -f "$SCHEMA_FILE"
