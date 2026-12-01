#!/usr/bin/env bash
# Sprawdza ostatni snapshot na tymczasowym Postgresie (bez ruszania produkcji).
# Liczy wiersze w clients i invoice. Domyślnie repozytorium lokalne.
# Użycie: ./scripts/verify-backup.sh [--from local|b2]
#
# Crontab (root), raz w miesiącu, kopia B2. Zegar VPS jest UTC:
#   CRON_TZ=Europe/Warsaw
#   30 4 1 * * /opt/app/scripts/verify-backup.sh --from b2 >> /var/log/kontenerki-backup-verify.log 2>&1
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=backup-env.sh
source "$SCRIPT_DIR/backup-env.sh"

usage() {
  cat >&2 <<EOF
Usage: $0 [--from local|b2]

Restores the latest snapshot into a throwaway PostgreSQL container and checks clients and invoice.
EOF
}

from=local
while [[ $# -gt 0 ]]; do
  case "$1" in
    --from)
      [[ $# -ge 2 ]] || backup_die "--from requires local or b2"
      from="$2"
      shift
      ;;
    --from=*) from="${1#--from=}" ;;
    -h|--help)
      usage
      exit 0
      ;;
    *) backup_die "unknown argument: $1" ;;
  esac
  shift
done

backup_require_file
backup_require_repo_vars "$from"
backup_assert_restic
command -v docker >/dev/null 2>&1 || backup_die "docker is not installed"

DB_USER="${DB_USER:-admin_user}"
DB_NAME="${DB_NAME:-db1}"
POSTGRES_IMAGE="${POSTGRES_IMAGE:-postgres:18}"
backup_assert_identifier DB_USER "$DB_USER"
backup_assert_identifier DB_NAME "$DB_NAME"

if docker info >/dev/null 2>&1; then
  DOCKER=(docker)
elif sudo -n docker info >/dev/null 2>&1; then
  DOCKER=(sudo -n docker)
else
  backup_die "Docker is not available"
fi

repo="$(backup_repo_for "$from")"
backup_log "latest snapshot ($from):"
restic -r "$repo" snapshots --latest 1

workdir="$(mktemp -d /tmp/kontenerki-verify.XXXXXX)"
cid=""
name="kontenerki-backup-verify-$(date +%Y%m%d%H%M%S)-$$"
cleanup() {
  if [[ -n "${name:-}" ]]; then
    "${DOCKER[@]}" rm -f "$name" >/dev/null 2>&1 || true
  fi
  if [[ -n "${workdir:-}" ]]; then
    rm -rf "$workdir"
  fi
}
trap cleanup EXIT

backup_log "restoring snapshot into a temporary directory"
restic -r "$repo" restore latest --target "$workdir"
dump="$(backup_find_dump "$workdir")"

backup_log "starting temporary $POSTGRES_IMAGE (no published ports)"
cid="$("${DOCKER[@]}" run -d \
  --name "$name" \
  -e "POSTGRES_USER=$DB_USER" \
  -e POSTGRES_PASSWORD=verify-only \
  -e "POSTGRES_DB=$DB_NAME" \
  "$POSTGRES_IMAGE")"

ready=0
for _ in $(seq 1 60); do
  if "${DOCKER[@]}" exec "$cid" pg_isready -U "$DB_USER" -d "$DB_NAME" >/dev/null 2>&1; then
    ready=1
    break
  fi
  sleep 1
done
[[ "$ready" == 1 ]] || backup_die "temporary PostgreSQL did not become ready"

backup_log "pg_restore into temporary database"
"${DOCKER[@]}" exec -i "$cid" \
  pg_restore -U "$DB_USER" -d "$DB_NAME" \
    --no-owner --no-acl --exit-on-error --single-transaction --no-password \
  < "$dump"

count_table() {
  local table="$1"
  local result
  [[ "$table" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]] || backup_die "invalid table: $table"
  result="$("${DOCKER[@]}" exec "$cid" \
    psql -U "$DB_USER" -d "$DB_NAME" -v ON_ERROR_STOP=1 -tA --no-password \
    -c "SELECT COUNT(*) FROM ${table}")"
  result="${result//[[:space:]]/}"
  [[ "$result" =~ ^[0-9]+$ ]] || backup_die "sanity check failed for $table"
  printf '%s' "$result"
}

clients="$(count_table clients)"
invoices="$(count_table invoice)"
backup_log "OK clients=$clients invoice=$invoices"
