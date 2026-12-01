#!/usr/bin/env bash
# Wspólne ładowanie /etc/kontenerki/backup.env dla skryptów backupu.
# Nie uruchamiaj bezpośrednio — źródłuj z pozostałych skryptów w scripts/.
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
  echo "Source this file from the backup scripts; do not execute it." >&2
  exit 1
fi

BACKUP_KEEP_DAILY=14
BACKUP_KEEP_WEEKLY=8
BACKUP_KEEP_MONTHLY=12
BACKUP_TAG=kontenerki-db
BACKUP_HOST=kontenerki

backup_log() {
  printf '%s %s\n' "$(date -Iseconds)" "$*"
}

backup_die() {
  backup_log "ERROR: $*" >&2
  exit 1
}

# Istniejące niepuste zmienne środowiska wygrywają z plikiem.
# Puste wartości w pliku są pomijane. Nieznane klucze są pomijane (plik jest root:600,
# ale i tak nie może nadpisać PATH ani uruchomić poleceń).
backup_load_env_file() {
  local file="$1"
  [[ -f "$file" ]] || return 1

  local line key val
  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line%$'\r'}"
    [[ "$line" =~ ^[[:space:]]*# ]] && continue
    [[ "$line" =~ ^[[:space:]]*$ ]] && continue
    [[ "$line" == *=* ]] || continue

    key="${line%%=*}"
    key="${key#"${key%%[![:space:]]*}"}"
    key="${key%"${key##*[![:space:]]}"}"
    val="${line#*=}"
    val="${val#"${val%%[![:space:]]*}"}"
    val="${val%"${val##*[![:space:]]}"}"

    if [[ ${#val} -ge 2 ]]; then
      if [[ "$val" == \"*\" ]]; then
        val="${val:1:${#val}-2}"
      elif [[ "$val" == \'*\' ]]; then
        val="${val:1:${#val}-2}"
      fi
    fi

    case "$key" in
      RESTIC_REPOSITORY|RESTIC_PASSWORD|RESTIC_REPOSITORY_B2|B2_ACCOUNT_ID|B2_ACCOUNT_KEY|BACKUP_HEALTHCHECK_URL|DB_PORT|DB_USER|DB_PASSWORD|DB_NAME|DB_CONTAINER|POSTGRES_IMAGE)
        ;;
      *)
        backup_log "WARN: ignoring unknown key in $file: $key"
        continue
        ;;
    esac

    [[ -n "$val" ]] || continue
    if [[ -z "${!key:-}" ]]; then
      printf -v "$key" '%s' "$val"
      export "$key"
    fi
  done < "$file"
}

backup_require_file() {
  local file="${BACKUP_ENV_FILE:-/etc/kontenerki/backup.env}"
  [[ -f "$file" ]] || backup_die "missing $file (copy scripts/backup.env.example and fill it in)"
  backup_load_env_file "$file" || backup_die "could not read $file"

  if [[ "$(id -u)" -eq 0 ]] && command -v stat >/dev/null 2>&1; then
    local mode
    mode="$(stat -c '%a' "$file" 2>/dev/null || true)"
    if [[ -n "$mode" && "$mode" != "600" && "$mode" != "400" ]]; then
      backup_log "WARN: $file mode is $mode (expected 600)"
    fi
  fi
}

backup_require_vars() {
  local key
  for key in "$@"; do
    [[ -n "${!key:-}" ]] || backup_die "$key is not set in ${BACKUP_ENV_FILE:-/etc/kontenerki/backup.env}"
  done
}

backup_export_restic() {
  export RESTIC_PASSWORD
  export RESTIC_FROM_PASSWORD="$RESTIC_PASSWORD"
  if [[ -n "${B2_ACCOUNT_ID:-}" ]]; then
    export B2_ACCOUNT_ID
  fi
  if [[ -n "${B2_ACCOUNT_KEY:-}" ]]; then
    export B2_ACCOUNT_KEY
  fi
}

# $1 = local|b2
backup_repo_for() {
  case "$1" in
    local) printf '%s' "$RESTIC_REPOSITORY" ;;
    b2) printf '%s' "$RESTIC_REPOSITORY_B2" ;;
    *) backup_die "--from must be local or b2 (got: $1)" ;;
  esac
}

backup_require_repo_vars() {
  case "$1" in
    local)
      backup_require_vars RESTIC_REPOSITORY RESTIC_PASSWORD
      ;;
    b2)
      backup_require_vars RESTIC_REPOSITORY_B2 RESTIC_PASSWORD B2_ACCOUNT_ID B2_ACCOUNT_KEY
      ;;
    *) backup_die "--from must be local or b2 (got: $1)" ;;
  esac
  backup_export_restic
}

backup_assert_restic() {
  command -v restic >/dev/null 2>&1 || backup_die "restic is not installed (apt install restic)"
  restic copy --help >/dev/null 2>&1 || backup_die "restic is too old; need the copy command (0.12+)"
}

backup_assert_identifier() {
  local label="$1"
  local value="$2"
  [[ "$value" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]] || backup_die "invalid $label: $value"
}

backup_assert_container() {
  local value="$1"
  [[ "$value" =~ ^[A-Za-z0-9][A-Za-z0-9_.-]*$ ]] || backup_die "invalid DB_CONTAINER: $value"
}

backup_forget() {
  local repo="$1"
  restic -r "$repo" forget \
    --tag "$BACKUP_TAG" \
    --keep-daily "$BACKUP_KEEP_DAILY" \
    --keep-weekly "$BACKUP_KEEP_WEEKLY" \
    --keep-monthly "$BACKUP_KEEP_MONTHLY" \
    --prune
}

# Katalog przywrócony przez restic: plik z --stdin-filename albo pierwszy *.dump.
backup_find_dump() {
  local dir="$1"
  local name="kontenerki-${DB_NAME}.dump"
  local found
  if [[ -f "$dir/$name" ]]; then
    printf '%s' "$dir/$name"
    return 0
  fi
  found="$(find "$dir" -type f -name '*.dump' -print -quit)"
  [[ -n "$found" ]] || backup_die "no .dump file in restored snapshot ($dir)"
  printf '%s' "$found"
}
