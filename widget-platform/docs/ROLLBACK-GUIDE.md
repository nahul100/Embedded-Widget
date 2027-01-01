# Rollback guide

## First response

1. Stop or pause further rollout and preserve application logs/metrics with correlation IDs.
2. Determine whether the incident is application-only, configuration/secret-related, or caused by a database migration/data change.
3. Do not run ad hoc destructive SQL, `flyway clean`, or `pg_restore --clean`.
4. Preserve the current database and take a fresh backup if it is still readable and safe to do so.

## Application-only rollback

If the schema remains compatible with the prior build, redeploy the last known-good application artifact and its compatible external configuration. Verify health, login, tenant isolation, public widget flows, notification delivery, and AI processing before restoring normal traffic. Keep secrets in the external secret store and do not print them while comparing configurations.

An application rollback does not roll back Flyway migrations. A prior build may fail to start if a migration removed or changed schema it expects. This is why schema migrations should use an expand/contract sequence: add compatible schema first, deploy code that uses it, and remove old schema only in a later release after old code is no longer needed.

## Database migration/data rollback

There are no automatic Flyway down migrations in this application. If a migration corrupted or irreversibly changed data:

1. Stop writes and background workers to prevent the affected state from changing further.
2. Preserve the current database for investigation.
3. Provision a separate empty recovery database and restore a verified pre-deployment backup using [the backup/recovery guide](./POSTGRES-BACKUP-RECOVERY.md).
4. Start the matching application version against the restored database with `NOTIFICATION_WORKER_ENABLED=false` and `AI_WORKER_ENABLED=false`; isolate external egress while validating.
5. Validate Flyway history and application behavior. A newer application may apply pending migrations at startup; review this before connecting it.
6. Plan an explicit cutover to the recovered database only after stakeholders approve the data-loss window and recovery point. Preserve the original database until the cutover is verified.

Restoring an old backup loses writes made after that backup. Do not restore directly over production: provision and verify the recovery database separately, then perform a controlled endpoint/connection cutover. If the required recovery point is newer than the last full backup, this procedure cannot reconstruct it; WAL archiving/PITR is not configured.
