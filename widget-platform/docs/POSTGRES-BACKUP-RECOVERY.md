# PostgreSQL backup and recovery

The scripts in `scripts/` use the PostgreSQL client utilities and a protected libpq passfile. They do not accept passwords as arguments, print passwords, create databases, or use `pg_restore --clean`.

## Requirements and credentials

- Install PostgreSQL client tools compatible with the database server and make `pg_dump`, `pg_restore`, and (for restore) `psql` available on `PATH`. Use the matching major version where possible.
- Configure `DB_HOST`, `DB_PORT` (optional; defaults to `5432`), `DB_NAME`, and `DB_USERNAME` for backup.
- Configure `PGPASSFILE` to a protected passfile, or use `%APPDATA%\postgresql\pgpass.conf`. A passfile record has the libpq format `host:port:database:username:password`; escape literal `:` and `\` in fields as documented by PostgreSQL. Do not put the password in a command, script parameter, `.env` file, or source control.
- On Windows, restrict the passfile ACL to the account that runs the script. For a dedicated passfile:

  ```powershell
  icacls $env:PGPASSFILE /inheritance:r
  icacls $env:PGPASSFILE /grant:r "$($env:USERNAME):(R,W)"
  ```

- Store backup archives and sidecars outside the repository in a directory with access controls and enough free space. Protect the backup directory at rest; the archive contains application data.

The script does not read or print `DB_PASSWORD`. PostgreSQL utilities authenticate through libpq using the passfile and are started with password prompting disabled, so a missing passfile entry fails instead of hanging for input. A backup role should be restricted to the database and given the read privileges required by `pg_dump` (schema usage, table/sequence reads, and large-object reads if used); avoid using a PostgreSQL superuser for routine backups.

## Create a backup

Set the connection values in the current PowerShell session or deployment environment, then run:

```powershell
$env:DB_HOST = 'db-host'
$env:DB_PORT = '5432'
$env:DB_NAME = 'widget_platform'
$env:DB_USERNAME = 'widget_backup'
$env:PGPASSFILE = "$env:APPDATA\postgresql\pgpass.conf"
$env:BACKUP_DIRECTORY = 'D:\widget-platform-backups'
$env:BACKUP_RETENTION_DAYS = '14'

.\scripts\Backup-Postgres.ps1 -BackupDirectory $env:BACKUP_DIRECTORY -RetentionDays ([int]$env:BACKUP_RETENTION_DAYS)
```

The script creates a timestamped custom-format `.dump` archive, runs `pg_restore --list` against it, writes a SHA-256 `.sha256` sidecar, and returns a non-zero exit code on failure. Retention considers only old top-level files matching the script's exact `embedded-widget-<database>-<UTC timestamp>.dump` naming pattern, with a matching checksum sidecar and a successful checksum and archive-list verification. Invalid or incomplete candidates are preserved with a warning. A matching sidecar is removed only when its matching archive is removed. Unrecognized files, partial files, and other applications' backups are not retention targets.

Run backups at least daily for a low-volume application. Choose frequency based on the maximum acceptable data loss; more frequent backups reduce the backup-based RPO but increase storage and operational costs. Copy completed archives and checksum sidecars to access-controlled, off-site or otherwise failure-independent storage. Periodically verify the off-site copy as well as the local one.

## Provision a dedicated recovery database

Use a PostgreSQL administrator connection to create a dedicated role and an empty database. Do not point recovery at the production database. The commands below avoid embedding a password; `\password` prompts interactively:

```sql
CREATE ROLE widget_recovery LOGIN;
```

In `psql`, set the role password:

```text
\password widget_recovery
```

Then create a fresh database owned by the restore/application role:

```sql
CREATE DATABASE widget_recovery OWNER widget_recovery TEMPLATE template0 ENCODING 'UTF8';
```

Run `CREATE DATABASE` outside a transaction. If an appropriately restricted recovery role already exists, use it rather than creating another. The restore script refuses non-empty targets; it does not drop or clean objects. A fresh database created from `template0` is the expected target.

## Restore and verify

Set the explicit recovery connection and production identity values. The production triplet is a safety guard: it must identify the configured production host, port, and database name. Use canonical host names so aliases do not bypass the string comparison.

```powershell
$env:RECOVERY_DB_HOST = 'recovery-db-host'
$env:RECOVERY_DB_PORT = '5432'
$env:RECOVERY_DB_USERNAME = 'widget_recovery'
$env:PRODUCTION_DB_HOST = 'production-db-host'
$env:PRODUCTION_DB_PORT = '5432'
$env:PRODUCTION_DB_NAME = 'widget_platform'
$env:PGPASSFILE = "$env:APPDATA\postgresql\pgpass.conf"

.\scripts\Restore-Postgres.ps1 `
  -BackupFile 'D:\widget-platform-backups\embedded-widget-widget_platform-20260101T120000000Z.dump' `
  -TargetDatabase 'widget_recovery'
```

Before any writes, restore:

1. Requires an explicit target database and recovery host/user.
2. Refuses a target tuple matching `PRODUCTION_DB_HOST`, `PRODUCTION_DB_PORT`, and `PRODUCTION_DB_NAME`.
3. Requires the backup's SHA-256 sidecar, verifies the archive hash and filename, and checks the archive with `pg_restore --list`.
4. Connects to the target and refuses user relations or non-default schemas.
5. Restores in one transaction with `--no-owner --no-acl --exit-on-error`; it does not create/drop databases, transfer ownership, restore source ACLs, or clean target objects.
6. Confirms the restored `public.flyway_schema_history` has successful migration records and no failed records.

The recovery role owns restored objects. Use the same role for the recovery application, or explicitly grant the recovery application's database role the required schema/table/sequence privileges before startup. The script refuses both an endpoint/name match and any target database with the configured production database name; keep recovery names distinct (for example, `widget_recovery`). This name guard is conservative but still depends on accurate production identity values and canonical hostnames. The archive is a database dump, not a role/cluster backup.

The restore does not run Flyway migrations from a newer application release. Start the intended application version against the recovery database to let its configured Flyway startup validation/apply pending migrations. For a recovery drill, set `NOTIFICATION_WORKER_ENABLED=false` and `AI_WORKER_ENABLED=false` before starting the application so restored pending jobs are not delivered or submitted to external providers. Keep external network egress blocked or use non-production sinks as an additional safeguard. Do not run registration or submission flows against a recovered production copy unless its integrations are isolated.

Verify the recovered application:

- Confirm startup completed with the intended `prod` profile and recovery DB endpoint; do not log connection passwords.
- Confirm Flyway startup validation/migration completed and `public.flyway_schema_history` contains successful records.
- Probe `/actuator/health/liveness` and `/actuator/health/readiness`; these expose aggregate status only, and readiness includes PostgreSQL.
- Sign in with an authorized recovery account and verify representative tenant-scoped dashboard reads without altering recovered customer data.
- Review sanitized application logs and confirm both workers remain disabled during the drill.
- When checks finish, shut down the recovery instance gracefully and retain or dispose of the recovery database according to the drill plan. Do not point a recovery instance at production integrations.

The scripts verify archive readability and checksum consistency; they do not prove that a complete application recovery will succeed. A checksum stored beside an archive detects accidental corruption but is not an authenticity control if both files can be changed together. Protect or separately sign/store checksums for tamper detection.

## Recovery objectives, scope, and drills

- **RPO** is bounded by the time since the last successful backup with off-site copy complete. Daily backups imply up to roughly one day of backup-based data loss; choose a shorter interval if the business requirement is tighter.
- **RTO** includes provisioning PostgreSQL, transferring the archive, restoring it, validating/applying migrations, starting the application, and verifying integrations and access. Measure it with recurring drills rather than estimating from dump duration alone.
- This procedure does **not** implement WAL archiving, continuous archiving, or point-in-time recovery. It also does not back up database roles, cluster-wide settings, PostgreSQL configuration, TLS certificates, application secrets, provider credentials, uploaded files outside PostgreSQL, or off-site storage credentials. Plan and test those separately.

At least quarterly, perform a repeatable drill using a disposable recovery database on a non-production PostgreSQL instance:

1. Select the most recent off-site archive and its checksum sidecar.
2. Provision an empty disposable database and restricted recovery role.
3. Run the restore script with production identity values set and the disposable endpoint as the recovery endpoint.
4. Start the matching application build against that database with both workers disabled and external egress blocked.
5. Verify health, Flyway, sign-in, and read-only tenant-scoped dashboard access; record elapsed restore and verification time.
6. Tear down only the disposable database through the approved DBA process, and record any gaps. Never use the production database for a drill.
