#!/usr/bin/env bash
# Przywraca najnowszy snapshot restic i podmienia bazę (DROP + import).
# Domyślnie repozytorium lokalne. --from b2 bierze kopię z Backblaze.
# Użycie: ./scripts/restore-from-backup.sh --yes [--from local|b2]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=backup-env.sh
source "$SCRIPT_DIR/backup-env.sh"

usage() {
  cat >&2 <<EOF
Usage: $0 --yes [--from local|b2]

Drops and recreates the database from the latest restic snapshot.
EOF
}

from=local
yes=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    --yes) yes=1 ;;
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

[[ "$yes" == 1 ]] || backup_die "refusing to drop the database without --yes"

backup_require_file
backup_require_repo_vars "$from"
backup_assert_restic

DB_PORT="${DB_PORT:-5431}"
DB_NAME="${DB_NAME:-db1}"
backup_assert_identifier DB_NAME "$DB_NAME"
[[ "$DB_PORT" =~ ^[0-9]+$ ]] || backup_die "invalid DB_PORT: $DB_PORT"

repo="$(backup_repo_for "$from")"
backup_log "WARNING: this will DROP database $DB_NAME on 127.0.0.1:$DB_PORT and replace it with the latest $from snapshot"
backup_log "latest snapshot ($from):"
restic -r "$repo" snapshots --latest 1

workdir="$(mktemp -d /tmp/kontenerki-restore.XXXXXX)"
trap 'rm -rf "$workdir"' EXIT

backup_log "restoring snapshot into a temporary directory"
restic -r "$repo" restore latest --target "$workdir"

dump="$(backup_find_dump "$workdir")"
backup_log "importing $dump"
"$SCRIPT_DIR/restore-database.sh" "$dump"
backup_log "restore finished"
