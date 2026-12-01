#!/usr/bin/env bash
# Importuje zrzut PostgreSQL do świeżej bazy db1 (docker compose: serwis db).
# Plain SQL zostaje na psql z hosta.
# Custom format (nagłówek PGDMP albo rozszerzenie .dump) idzie przez pg_restore
# z obrazu postgres:18, żeby wersja klienta nie zależała od hosta.
# Użycie: ./scripts/restore-database.sh /ścieżka/do/zrzutu.sql
#         ./scripts/restore-database.sh /ścieżka/do/kontenerki-db1.dump
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <dump.sql|dump.dump>" >&2
  exit 1
fi

DUMP="$1"
if [[ ! -f "$DUMP" ]]; then
  echo "File not found: $DUMP" >&2
  exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=backup-env.sh
source "$SCRIPT_DIR/backup-env.sh"

env_file="${BACKUP_ENV_FILE:-/etc/kontenerki/backup.env}"
if [[ -f "$env_file" ]]; then
  backup_load_env_file "$env_file"
fi

ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$ROOT"

DB_PORT="${DB_PORT:-5431}"
DB_USER="${DB_USER:-admin_user}"
DB_PASSWORD="${DB_PASSWORD:-postgres}"
DB_NAME="${DB_NAME:-db1}"
POSTGRES_IMAGE="${POSTGRES_IMAGE:-postgres:18}"

backup_assert_identifier DB_USER "$DB_USER"
backup_assert_identifier DB_NAME "$DB_NAME"
[[ "$DB_PORT" =~ ^[0-9]+$ ]] || backup_die "invalid DB_PORT: $DB_PORT"

export PGPASSWORD="$DB_PASSWORD"

restore_plain_sql() {
  if ! pg_isready -h localhost -p "$DB_PORT" -U "$DB_USER" >/dev/null 2>&1; then
    echo "PostgreSQL not reachable on localhost:$DB_PORT — starting docker compose db..."
    if docker compose up -d db 2>/dev/null; then
      :
    elif sudo docker compose up -d db 2>/dev/null; then
      :
    else
      echo "Could not start db service. Start PostgreSQL manually or fix Docker permissions." >&2
      exit 1
    fi
  fi

  echo "Waiting for PostgreSQL..."
  for _ in $(seq 1 30); do
    if pg_isready -h localhost -p "$DB_PORT" -U "$DB_USER" >/dev/null 2>&1; then
      break
    fi
    sleep 1
  done

  if ! pg_isready -h localhost -p "$DB_PORT" -U "$DB_USER" >/dev/null 2>&1; then
    echo "PostgreSQL not ready on localhost:$DB_PORT (set DB_PORT to match docker compose mapping, often 5431 or 5432)." >&2
    exit 1
  fi

  echo "Recreating database $DB_NAME..."
  psql -h localhost -p "$DB_PORT" -U "$DB_USER" -d postgres -v ON_ERROR_STOP=1 <<SQL
SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '$DB_NAME' AND pid <> pg_backend_pid();
DROP DATABASE IF EXISTS "$DB_NAME";
CREATE DATABASE "$DB_NAME";
SQL

  echo "Importing dump..."
  psql -h localhost -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" -v ON_ERROR_STOP=1 -f "$DUMP"

  echo "Repairing broken invoice/bill foreign keys (orphan seller_id/customer_id)..."
  psql -h localhost -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" -v ON_ERROR_STOP=1 -f "$ROOT/scripts/fix-invoice-fk-integrity.sql"

  echo "Applying optional post-restore migrations..."
  psql -h localhost -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" -v ON_ERROR_STOP=1 -f "$ROOT/scripts/post-restore-migrations.sql"

  echo "Done. Start API with: DB_HOST=localhost DB_PORT=$DB_PORT ./gradlew run"
  echo "If startup still fails on schema migration, set DB_AUTO_MIGRATE=false in .env"
}

restore_custom_dump() {
  if docker info >/dev/null 2>&1; then
    DOCKER=(docker)
  elif sudo -n docker info >/dev/null 2>&1; then
    DOCKER=(sudo -n docker)
  else
    backup_die "Docker is required to restore a custom-format dump with $POSTGRES_IMAGE"
  fi

  pg_ready() {
    if command -v pg_isready >/dev/null 2>&1; then
      pg_isready -h 127.0.0.1 -p "$DB_PORT" -U "$DB_USER" >/dev/null 2>&1
    else
      "${DOCKER[@]}" run --rm --network host "$POSTGRES_IMAGE" \
        pg_isready -h 127.0.0.1 -p "$DB_PORT" -U "$DB_USER" >/dev/null 2>&1
    fi
  }

  if ! pg_ready; then
    echo "PostgreSQL not reachable on 127.0.0.1:$DB_PORT — starting docker compose db..."
    if docker compose up -d db 2>/dev/null; then
      :
    elif sudo -n docker compose up -d db 2>/dev/null; then
      :
    else
      backup_die "Could not start db service. Start PostgreSQL manually or fix Docker permissions."
    fi
  fi

  echo "Waiting for PostgreSQL..."
  ready=0
  for _ in $(seq 1 30); do
    if pg_ready; then
      ready=1
      break
    fi
    sleep 1
  done
  [[ "$ready" == 1 ]] || backup_die "PostgreSQL not ready on 127.0.0.1:$DB_PORT (set DB_PORT to match docker compose mapping, often 5431 or 5432)."

  echo "Recreating database $DB_NAME..."
  "${DOCKER[@]}" run --rm --network host -e "PGPASSWORD=$DB_PASSWORD" -i "$POSTGRES_IMAGE" \
    psql -h 127.0.0.1 -p "$DB_PORT" -U "$DB_USER" -d postgres -v ON_ERROR_STOP=1 --no-password \
    <<SQL
SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '$DB_NAME' AND pid <> pg_backend_pid();
DROP DATABASE IF EXISTS "$DB_NAME";
CREATE DATABASE "$DB_NAME";
SQL

  echo "Importing custom-format dump with $POSTGRES_IMAGE..."
  "${DOCKER[@]}" run --rm --network host -e "PGPASSWORD=$DB_PASSWORD" -i "$POSTGRES_IMAGE" \
    pg_restore -h 127.0.0.1 -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" \
      --no-owner --no-acl --exit-on-error --no-password \
    < "$DUMP"

  echo "Repairing broken invoice/bill foreign keys (orphan seller_id/customer_id)..."
  "${DOCKER[@]}" run --rm --network host -e "PGPASSWORD=$DB_PASSWORD" -i "$POSTGRES_IMAGE" \
    psql -h 127.0.0.1 -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" -v ON_ERROR_STOP=1 --no-password \
    < "$ROOT/scripts/fix-invoice-fk-integrity.sql"

  echo "Applying optional post-restore migrations..."
  "${DOCKER[@]}" run --rm --network host -e "PGPASSWORD=$DB_PASSWORD" -i "$POSTGRES_IMAGE" \
    psql -h 127.0.0.1 -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" -v ON_ERROR_STOP=1 --no-password \
    < "$ROOT/scripts/post-restore-migrations.sql"

  echo "Done. Start API with: DB_HOST=localhost DB_PORT=$DB_PORT ./gradlew run"
  echo "If startup still fails on schema migration, set DB_AUTO_MIGRATE=false in .env"
}

magic="$(head -c 5 -- "$DUMP" || true)"
if [[ "$DUMP" == *.dump || "$magic" == "PGDMP" ]]; then
  restore_custom_dump
else
  restore_plain_sql
fi
