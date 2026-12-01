#!/usr/bin/env bash
# Codzienny logiczny backup PostgreSQL (db1): pg_dump -Fc z kontenera db,
# szyfrowany restic lokalnie, potem kopia na Backblaze B2.
# Sekrety: /etc/kontenerki/backup.env (nadpisz ścieżkę przez BACKUP_ENV_FILE).
#
# Crontab (root). Zegar VPS jest UTC — CRON_TZ trzyma 03:15 czasu Warszawy:
#   CRON_TZ=Europe/Warsaw
#   15 3 * * * /opt/app/scripts/backup-database.sh >> /var/log/kontenerki-backup.log 2>&1
set -euo pipefail
set -E

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=backup-env.sh
source "$SCRIPT_DIR/backup-env.sh"

LOCK_FILE="${LOCK_FILE:-/var/lock/kontenerki-backup.lock}"
umask 077
command -v flock >/dev/null 2>&1 || backup_die "flock is not installed"

exec 9>"$LOCK_FILE"
if ! flock -n 9; then
  backup_die "another backup is already running"
fi

FAIL_NOTIFIED=0
ping_fail() {
  [[ "$FAIL_NOTIFIED" == 1 ]] && return 0
  FAIL_NOTIFIED=1
  [[ -n "${BACKUP_HEALTHCHECK_URL:-}" ]] || return 0
  command -v curl >/dev/null 2>&1 || return 0
  curl -fsS -m 20 --retry 3 "${BACKUP_HEALTHCHECK_URL%/}/fail" >/dev/null || true
}
backup_die() {
  backup_log "ERROR: $*" >&2
  ping_fail
  exit 1
}
trap 'code=$?; backup_log "ERROR: backup failed (exit $code)" >&2; ping_fail; exit "$code"' ERR

backup_require_file
backup_require_vars RESTIC_REPOSITORY RESTIC_PASSWORD RESTIC_REPOSITORY_B2 B2_ACCOUNT_ID B2_ACCOUNT_KEY
backup_export_restic
backup_assert_restic

DB_CONTAINER="${DB_CONTAINER:-db}"
DB_USER="${DB_USER:-admin_user}"
DB_NAME="${DB_NAME:-db1}"
backup_assert_identifier DB_USER "$DB_USER"
backup_assert_identifier DB_NAME "$DB_NAME"
backup_assert_container "$DB_CONTAINER"

if docker info >/dev/null 2>&1; then
  DOCKER=(docker)
elif sudo -n docker info >/dev/null 2>&1; then
  DOCKER=(sudo -n docker)
else
  backup_die "docker is not available"
fi

if [[ -z "${BACKUP_HEALTHCHECK_URL:-}" ]]; then
  backup_log "WARN: BACKUP_HEALTHCHECK_URL is empty; backup will run without a dead-man alert"
fi

if [[ "$RESTIC_REPOSITORY" == /* ]]; then
  repo_parent="$(dirname "$RESTIC_REPOSITORY")"
  case "$repo_parent" in
    /|/etc|/etc/*|/opt/app|/opt/app/*)
      backup_die "RESTIC_REPOSITORY must live outside /opt/app and /etc (got $RESTIC_REPOSITORY)"
      ;;
  esac
  mkdir -p "$repo_parent"
  case "$repo_parent" in
    /var/backups|/var|/usr|/tmp|/opt)
      ;;
    *)
      chmod 700 "$repo_parent"
      ;;
  esac
fi

if ! restic -r "$RESTIC_REPOSITORY" cat config >/dev/null; then
  backup_die "local restic repository is not initialized ($RESTIC_REPOSITORY). Run: restic -r \"$RESTIC_REPOSITORY\" init"
fi

running="$("${DOCKER[@]}" inspect -f '{{.State.Running}}' "$DB_CONTAINER" 2>/dev/null || true)"
[[ "$running" == "true" ]] || backup_die "container $DB_CONTAINER is not running"

dump_name="kontenerki-${DB_NAME}.dump"
backup_log "pg_dump $DB_NAME from container $DB_CONTAINER"
"${DOCKER[@]}" exec \
  -e "BACKUP_DB_USER=$DB_USER" \
  -e "BACKUP_DB_NAME=$DB_NAME" \
  "$DB_CONTAINER" \
  sh -c 'export PGPASSWORD="${POSTGRES_PASSWORD:-}"; exec pg_dump --no-password -U "$BACKUP_DB_USER" -d "$BACKUP_DB_NAME" -Fc --no-owner --no-acl' \
  | restic -r "$RESTIC_REPOSITORY" backup \
      --stdin \
      --stdin-filename "$dump_name" \
      --host "$BACKUP_HOST" \
      --tag "$BACKUP_TAG"

if ! restic -r "$RESTIC_REPOSITORY_B2" cat config >/dev/null; then
  backup_die "B2 restic repository is not initialized ($RESTIC_REPOSITORY_B2). Run: restic -r \"$RESTIC_REPOSITORY_B2\" init"
fi

backup_log "copying new snapshots to B2"
restic -r "$RESTIC_REPOSITORY_B2" copy --from-repo "$RESTIC_REPOSITORY"

backup_log "applying retention locally (daily=$BACKUP_KEEP_DAILY weekly=$BACKUP_KEEP_WEEKLY monthly=$BACKUP_KEEP_MONTHLY)"
backup_forget "$RESTIC_REPOSITORY"

backup_log "applying retention on B2"
backup_forget "$RESTIC_REPOSITORY_B2"

backup_log "backup finished"
if [[ -n "${BACKUP_HEALTHCHECK_URL:-}" ]]; then
  if ! command -v curl >/dev/null 2>&1; then
    backup_log "WARN: curl is missing; healthcheck was not pinged"
  elif ! curl -fsS -m 20 --retry 3 "${BACKUP_HEALTHCHECK_URL%/}" >/dev/null; then
    backup_log "WARN: healthcheck ping failed"
  else
    backup_log "healthcheck ping ok"
  fi
fi
