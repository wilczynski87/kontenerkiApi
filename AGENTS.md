# AGENTS.md

## Cursor Cloud specific instructions

### Project overview

Kontenerki is a Kotlin/Ktor backend API for managing container and yard rentals. It uses PostgreSQL (via Exposed ORM), JWT authentication, and Koin for DI. See `README.md` for the official feature list and build/run tasks.

### Prerequisites

- **JDK 21** (required by `jvmToolchain(21)` in `build.gradle.kts`)
- **Docker** (for PostgreSQL)
- A local JAR dependency exists at `libs/library-1.0.1.jar` (checked into the repo)

### Running PostgreSQL

Start only the `db` service from docker-compose (the `api` and `email` services reference external repos):

```sh
docker compose up -d db
```

The container exposes PostgreSQL on host port **5431** (mapped to container port 5432). Credentials: user=`admin_user`, password=`postgres`, database=`db1`.

### Environment variables

Copy `.env.example` to `.env` at the repo root (`.env` is gitignored). Put real `GOOGLE_CLIENT_SECRET`, `GOOGLE_REFRESH_TOKEN`, and `KSEF_TOKEN` only in `.env` — not in committed files.

For **Gradle on the host**, use `DB_HOST=localhost` and `DB_PORT=5432` (or `5431` if Docker maps Postgres to 5431).

For **docker compose**, set `DB_PORT=5431` in `.env` for the host mapping; compose overrides `DB_HOST`/`DB_PORT` for the `api` service on the internal network.

The **email** service requires `INTERNAL_API_KEY` (same value as in the API `.env`), plus **single** `GOOGLE_CLIENT_ID` + `GOOGLE_CLIENT_SECRET` + `GOOGLE_REFRESH_TOKEN` (Gmail OAuth — one Desktop/Web client only) and `EMAIL_USER`. Compose sets `API_NAME=api` for container networking. Quote values that contain spaces or `|` (e.g. `JWT_REALM`, `KSEF_TOKEN`).

**Google Sign-In vs Gmail:** Magazynki login accepts multiple audiences via env var `GOOGLE_CLIENT_IDS` (web + Android, comma-separated). Do **not** put that list into secret `GOOGLE_CLIENT_ID` — email will then fail with `The OAuth client was not found`.

### Docker Compose (full stack)

```sh
cp .env.example .env   # if missing
docker compose up -d --build
```

API: `http://localhost:8100`. Database from the host: `localhost:${DB_PORT}` (default `5431`).

`docker-compose.dev.yml` also builds `web` and `email` from sibling repos (`../kontenerkiWeb`, `../kontenerkiEmail`).

When `API_ENV=DEV`, the app auto-creates database tables on startup via `SchemaUtils.createMissingTablesAndColumns`. Set `DB_AUTO_MIGRATE=false` to skip this after importing a SQL dump (see below).

On every startup (including PROD), the API ensures KSeF schema objects exist: `invoice.ksef_number` and table `ksef_session_invoice_status` (see `KsefSchemaMigration.kt`). Disable with `DB_KSEF_SCHEMA_MIGRATE=false`.

On every startup (including PROD), the API ensures the `gate_event` table exists (see `GateEventSchemaMigration.kt`). Disable with `DB_GATE_EVENT_SCHEMA_MIGRATE=false`.

On every startup (including PROD), the API ensures `clients.password` exists (see `ClientPasswordSchemaMigration.kt`). Disable with `DB_CLIENT_PASSWORD_SCHEMA_MIGRATE=false`.

On every startup (including PROD), the API ensures unique indexes on client emails (`client_personal_data.email`, `client_company_data.email`) and PESEL (`client_personal_data.pesel`). Skips creation when duplicates already exist. Disable with `DB_CLIENT_UNIQUE_MIGRATE=false`.

On every startup (including PROD), the API ensures the `settlement_mail_send` table exists (see `SettlementMailSendSchemaMigration.kt`). Disable with `DB_SETTLEMENT_MAIL_SEND_SCHEMA_MIGRATE=false`.

### Restoring a PostgreSQL dump

Import into a **fresh** `db1` (avoids duplicate tables / broken migrations):

```sh
chmod +x scripts/restore-database.sh
./scripts/restore-database.sh /path/to/kontenerki-db1-YYYYMMDD.sql
```

Plain `.sql` still goes through host `psql`. A custom-format dump (file header `PGDMP`, or a `.dump` file) is restored with `pg_restore` from the `postgres:18` image. Daily backups and restore from restic are in [Database backup](#database-backup).

Then copy `.env.example` → `.env` (must include `JWT_SECRET`) and run:

```sh
DB_HOST=localhost DB_PORT=5431 ./gradlew run
```

If startup fails on `createMissingTablesAndColumns`, either re-run `scripts/post-restore-migrations.sql` or set `DB_AUTO_MIGRATE=false` in `.env` and start again.

If you see `fk_invoice_seller_id__id` violations, run `scripts/fix-invoice-fk-integrity.sql` (included in `restore-database.sh`) or let the API repair orphans on startup (`DB_REPAIR_FK`, default on).

Invoice tables in PostgreSQL are usually lowercase (`invoice`, `bill`, `subjects`, etc.). Set `DB_PORT` in `.env` to match your Docker port mapping (often `5431` or `5432`).

### Running the application locally

The app reads `DB_HOST` and `DB_PORT` from environment/config. The `application.yaml` defaults `DB_HOST` to `db` (docker service name), so for local Gradle runs override it:

```sh
DB_HOST=localhost DB_PORT=5431 ./gradlew run
```

The API starts on port **8100**.

### Build, test, lint

| Task | Command |
|---|---|
| Build (skip tests) | `./gradlew build -x test` |
| Run tests | `./gradlew test` |
| Run app | `DB_HOST=localhost DB_PORT=5431 ./gradlew run` |

There is no separate lint tool configured; Kotlin compiler warnings serve that role.

### Authentication (dev)

The dev login is hardcoded in `AuthServiceImpl`: email=`ppp`, password=`ppp`. Use `POST /auth/login` with JSON body `{"email":"ppp","password":"ppp"}` to get a JWT. Pass it as `Authorization: Bearer <token>` for authenticated routes.

**Google Sign-In (Magazynki clients):** `POST /auth/google` with JSON body `{"idToken":"<Google ID token>"}`. Server verifies the token against `GOOGLE_CLIENT_ID` (comma-separated list for web + Android client IDs). Links Google `sub` to an existing client by email on first login; stores `clients.google_sub`. Returns the same JWT format as password login. Requires a real Google OAuth client ID (placeholder `1234567890` disables verification).

### KSeF integration

KSeF (Krajowy System e-Faktur) API v2 is integrated under `com.kontenery.ksef` (client → repository → service → `/ksef` routes). Authentication uses a **KSeF system token** (generated in the KSeF portal), not the app JWT.

With **`API_ENV=DEV`**, KSeF defaults to **TEST (sandbox)**: `https://api-test.ksef.mf.gov.pl`, API `v2`, `KSEF_NIP` from `.env` or `8943278612`. Override with `KSEF_ENV` (`TEST` | `DEMO` | `PRODUCTION`) or explicit `KSEF_BASE_URL`. Production URL is blocked when `API_ENV=DEV`.

Add to `.env` (copy from `.env.example`):

```
KSEF_ENV=TEST
KSEF_BASE_URL=https://api-test.ksef.mf.gov.pl
KSEF_API_SUFFIX=v2
KSEF_NIP=8943278612
KSEF_TOKEN=<token from KSeF TEST portal — same NIP as KSEF_NIP>
```

Optional: `KSEF_TOKEN_FILE=/path/to/token.txt` instead of `KSEF_TOKEN`.

`docker compose` sets `DB_HOST=db`, `KSEF_ENV=TEST` and sandbox URL on the `api` service unless `.env` overrides them.

For production: `API_ENV=PROD`, `KSEF_ENV=PRODUCTION`, `KSEF_BASE_URL=https://api.ksef.mf.gov.pl`, and a production token.

JWT-protected endpoints:

- `GET /ksef/login` — authenticate to KSeF and return access token metadata
- `GET /ksef/invoices` — list invoice metadata (`pageOffset`, `pageSize` 10–250, optional `from`/`to` ISO dates, `subjectType` default `Subject1`)
- `POST /ksef/invoices/send` — map `Invoice` (domain DTO) to FA(3) XML and send via KSeF online session
- `POST /ksef/invoices/{invoiceNumber}/send` — load invoice from DB by **invoice number**, then send to KSeF (returns `sessionReferenceNumber`, `invoiceReferenceNumber`, optional `ksefNumber`)

Invoice creation (`POST /invoice/...`) for VAT clients: build invoice in memory → send to KSeF → save to DB with `ksefNumber` → persist KSeF session status after save. Lookup by invoice number: `GET /invoice/{invoiceNumber}/id`.

Mapper: `ksef/mapper/InvoiceToKsefFa3Mapper.kt` (`Invoice` → XML FA v3).

### Przelewy24 (P24)

Online payments under `com.kontenery.p24`. Magazynki creates sessions via JWT (`POST /p24/transactions/forClient`); internal tools use `X-Internal-Key`. P24 posts status to a public webhook. Confirmed charges create a ledger `Payment` (`method=przelewy24`).

With **`API_ENV=DEV`**, P24 defaults to **SANDBOX** and **mock mode** when merchant/CRC/API key are missing. Production (`P24_ENV=PRODUCTION`) is blocked when `API_ENV=DEV`.

Add to `.env`:

```
P24_ENV=SANDBOX
P24_MERCHANT_ID=
P24_POS_ID=
P24_CRC=
P24_API_KEY=
P24_URL_STATUS=https://<public-api-host>/p24/notification
P24_MOCK=true
```

Deploy (GitHub environment `kontenerki`) must define:

- **Secrets:** `P24_MERCHANT_ID`, `P24_POS_ID`, `P24_CRC`, `P24_API_KEY`
- **Variables:** `P24_ENV`, `P24_URL_STATUS`, optional `P24_BASE_URL` / `P24_PAYMENT_URL` / `P24_MOCK`

Schema: table `p24_transaction` (Exposed auto-migrate in DEV; `P24SchemaMigration` on PROD). Disable with `DB_P24_SCHEMA_MIGRATE=false`.

Endpoints:

- `POST /p24/transactions/forClient` — register for logged-in client (JWT) → `redirectUrl` (`clientId` from token; body: `amount`, optional `urlReturn` / `email` / `description` / `invoiceNumbers`)
- `POST /p24/transactions` — register (internal API key) → `redirectUrl`
- `GET /p24/transactions/{sessionId}` — status (internal API key)
- `POST /p24/notification` — P24 webhook (CRC-verified; respond `OK`)

### Settlement mail

JWT-protected. Preview does not send. Send stores `lastSentAt` only after the email service confirms delivery.

- `GET /settlement/{clientId}` — operations plus `lastSentAt` (ISO-8601 or `null`)
- `GET /settlement/{clientId}/preview` — HTML preview, no send
- `GET /settlement/{clientId}/lastSend` — `{ "clientId", "lastSentAt" }`
- `POST /settlement/{clientId}/send` — sends the settlement mail and returns `{ "clientId", "lastSentAt", "recipient" }`

With email `ENV=DEV`, the email service redirects the recipient to the test address.

### Periodic invoices (cron)

On the 1st of each month, host cron should call the internal endpoint (no JWT):

`POST /internal/invoice/sendInvoices/forAll` with header `X-Internal-Key: <INTERNAL_API_KEY>`.

The endpoint **skips** (HTTP 200 `{ "skipped": true, "reason": "periodic_auto_send_disabled" }`) unless auto-send is enabled via MagazynkiFat toggle (`GET`/`POST /invoice/settings/periodicAutoSend`, JWT). Default: **disabled**.

Optional query `period` (ISO date); default = current month (`LocalDate.now()` → start of month).

Script: [`scripts/cron-send-periodic-invoices.sh`](scripts/cron-send-periodic-invoices.sh)

Env on the host (or exported before the script):

- `INTERNAL_API_KEY` — required; same value as API `.env`
- `API_BASE_URL` — optional; default `http://127.0.0.1:8100`

Crontab example (06:00 on day 1):

```
0 6 1 * * /opt/app/scripts/cron-send-periodic-invoices.sh >> /var/log/kontenerki-periodic-invoices.log 2>&1
```

Manual test:

```sh
export INTERNAL_API_KEY=...
export API_BASE_URL=http://127.0.0.1:8100
./scripts/cron-send-periodic-invoices.sh
# or:
curl -fsS -X POST -H "X-Internal-Key: $INTERNAL_API_KEY" \
  "$API_BASE_URL/internal/invoice/sendInvoices/forAll"
```

JWT UI path remains: `POST /invoice/sendInvoices/forAll` (authenticated).

### Database backup

Daily logical backup of `db1`: `pg_dump -Fc` from the running `db` container, encrypted with restic, stored in two places.

- Live database in the `postgres_data` volume.
- Local restic repository `/var/backups/kontenerki/restic` (fast restore, outside `/opt/app`, so deploy `rsync --delete` does not remove it).
- Off-site copy on Backblaze B2 (a different provider than the OVH VPS).

Retention on both copies: 14 daily, 8 weekly, 12 monthly. `RESTIC_PASSWORD` is the only key to every copy. Keep it in a password manager as well as on the VPS. Losing it makes the backups unreadable.

Scripts:

- [`scripts/backup-database.sh`](scripts/backup-database.sh) — dump, local snapshot, `restic copy` to B2, then forget/prune. Any failed step exits non-zero and pings `BACKUP_HEALTHCHECK_URL/fail` when that URL is set.
- [`scripts/verify-backup.sh`](scripts/verify-backup.sh) — restores the latest snapshot into a throwaway `postgres:18` container (no published port) and runs `SELECT COUNT(*)` on `clients` and `invoice`.
- [`scripts/restore-from-backup.sh`](scripts/restore-from-backup.sh) — restores the latest snapshot and **drops** `db1`. Requires `--yes`.
- [`scripts/restore-database.sh`](scripts/restore-database.sh) — import one dump file (plain SQL or custom format).
- [`scripts/backup.env.example`](scripts/backup.env.example) — template. The real file is `/etc/kontenerki/backup.env` (`chmod 600`), not `/opt/app/.env` and not git.

One-time setup on the VPS (root), after the scripts are deployed to `/opt/app`:

```sh
apt install restic
restic copy --help >/dev/null   # needs restic 0.12+; if this fails, install a current release
mkdir -p /etc/kontenerki /var/backups/kontenerki
chmod 700 /etc/kontenerki /var/backups/kontenerki
cp /opt/app/scripts/backup.env.example /etc/kontenerki/backup.env
chmod 600 /etc/kontenerki/backup.env
# Fill RESTIC_PASSWORD (long random), B2_ACCOUNT_ID, B2_ACCOUNT_KEY,
# RESTIC_REPOSITORY_B2=b2:<bucket>:/kontenerki, and DB_PASSWORD (same as POSTGRES_PASSWORD).
# Create a B2 bucket and an application key limited to that bucket.
# Optional: a Healthchecks.io check (period 24h) and put its ping URL in BACKUP_HEALTHCHECK_URL.

set -a
. /etc/kontenerki/backup.env
set +a
restic -r "$RESTIC_REPOSITORY" init
restic -r "$RESTIC_REPOSITORY_B2" init
```

The B2 application key needs read and write on that bucket. `DB_PASSWORD` in `backup.env` is used only by restore (the dump itself runs inside the `db` container).

Crontab (root). The VPS clock is UTC; `CRON_TZ` keeps the schedule in Europe/Warsaw, outside a normal deploy:

```
CRON_TZ=Europe/Warsaw
15 3 * * * /opt/app/scripts/backup-database.sh >> /var/log/kontenerki-backup.log 2>&1
30 4 1 * * /opt/app/scripts/verify-backup.sh --from b2 >> /var/log/kontenerki-backup-verify.log 2>&1
```

Manual run:

```sh
/opt/app/scripts/backup-database.sh
/opt/app/scripts/verify-backup.sh --from b2
```

Restore over the live database (destructive — drops `db1`):

```sh
# local repository, no download
/opt/app/scripts/restore-from-backup.sh --yes

# VPS disk is gone; only B2 is left. Install restic, restore backup.env
# (same RESTIC_PASSWORD and B2 keys), start the db container, then:
/opt/app/scripts/restore-from-backup.sh --yes --from b2
```

Do that against production only when you mean to replace `db1`. To rehearse, run `verify-backup.sh` (it does not touch the live database) or point `DB_PORT` at a separate PostgreSQL.

An empty `BACKUP_HEALTHCHECK_URL` does not stop the backup. The script logs a warning. After a successful run it pings the URL; on failure it pings `<url>/fail`.

### Key gotchas

- The `email` service (separate repo at `../kontenerkiEmail`) is optional. The API catches exceptions if it's unavailable -- invoice-sending features won't work but the app runs fine.
- Tests use H2 in-memory database, so PostgreSQL is not needed for `./gradlew test`.
- The Gradle wrapper downloads Gradle 8.13 on first run, which takes time. Subsequent builds use the cached distribution.
- `--no-daemon` is recommended in ephemeral environments to avoid leftover daemon processes.
