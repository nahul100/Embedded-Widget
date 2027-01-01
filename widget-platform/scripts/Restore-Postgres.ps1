[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$BackupFile,
    [Parameter(Mandatory = $true)]
    [string]$TargetDatabase,
    [string]$PgRestorePath,
    [string]$PsqlPath
)

$ErrorActionPreference = 'Stop'

function Get-RequiredEnvironmentValue([string]$Name) {
    $value = [Environment]::GetEnvironmentVariable($Name)
    if ([string]::IsNullOrWhiteSpace($value)) {
        throw "Required environment variable $Name is missing or blank."
    }
    return $value
}

function Get-PostgresPort([string]$Name, [int]$DefaultValue) {
    $value = [Environment]::GetEnvironmentVariable($Name)
    if ([string]::IsNullOrWhiteSpace($value)) {
        return $DefaultValue
    }
    $parsed = 0
    if (-not [int]::TryParse($value, [ref]$parsed) -or $parsed -lt 1 -or $parsed -gt 65535) {
        throw "$Name must be an integer PostgreSQL port from 1 through 65535."
    }
    return $parsed
}

function Resolve-PostgresProgram([string]$ExplicitPath, [string]$ProgramName) {
    if (-not [string]::IsNullOrWhiteSpace($ExplicitPath)) {
        if (-not (Test-Path -LiteralPath $ExplicitPath -PathType Leaf)) {
            throw "$ProgramName was not found at the specified path."
        }
        return (Resolve-Path -LiteralPath $ExplicitPath).Path
    }
    $program = Get-Command "$ProgramName.exe" -CommandType Application -ErrorAction SilentlyContinue
    if ($null -eq $program) {
        $program = Get-Command $ProgramName -CommandType Application -ErrorAction SilentlyContinue
    }
    if ($null -eq $program) {
        throw "$ProgramName was not found on PATH. Install the PostgreSQL client tools or specify its path."
    }
    return $program.Source
}

function Get-PostgresPassfilePath {
    $path = $env:PGPASSFILE
    if ([string]::IsNullOrWhiteSpace($path)) {
        if ([string]::IsNullOrWhiteSpace($env:APPDATA)) {
            throw 'APPDATA is unavailable and PGPASSFILE is not configured.'
        }
        $path = Join-Path (Join-Path $env:APPDATA 'postgresql') 'pgpass.conf'
    }
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        throw 'PostgreSQL passfile not found. Configure PGPASSFILE or the standard Windows pgpass.conf; passwords are not accepted as script arguments.'
    }
    return (Resolve-Path -LiteralPath $path).Path
}

function Invoke-Psql([string]$Program, [string[]]$ConnectionArguments, [string]$Query) {
    $arguments = @(
        '--no-password',
        '--no-psqlrc',
        '--no-align',
        '--tuples-only',
        '--set=ON_ERROR_STOP=1'
    ) + $ConnectionArguments + @('--command', $Query)
    $result = & $Program @arguments
    if ($LASTEXITCODE -ne 0) {
        throw "psql query failed with exit code $LASTEXITCODE."
    }
    return ($result | Out-String).Trim()
}

try {
    $targetHost = Get-RequiredEnvironmentValue 'RECOVERY_DB_HOST'
    $targetUser = Get-RequiredEnvironmentValue 'RECOVERY_DB_USERNAME'
    $targetPort = Get-PostgresPort 'RECOVERY_DB_PORT' 5432
    $productionHost = Get-RequiredEnvironmentValue 'PRODUCTION_DB_HOST'
    $productionName = Get-RequiredEnvironmentValue 'PRODUCTION_DB_NAME'
    $productionPort = Get-PostgresPort 'PRODUCTION_DB_PORT' 5432
    $null = Get-PostgresPassfilePath

    if ([string]::IsNullOrWhiteSpace($TargetDatabase)) {
        throw 'TargetDatabase must name an explicitly prepared recovery database.'
    }
    $normalizeHost = {
        param([string]$HostName)
        return $HostName.Trim().TrimEnd('.').ToLowerInvariant()
    }
    $sameEndpoint = (& $normalizeHost $targetHost) -eq (& $normalizeHost $productionHost) -and
        $targetPort -eq $productionPort -and
        $TargetDatabase.Trim().ToLowerInvariant() -eq $productionName.Trim().ToLowerInvariant()
    $sameDatabaseName = $TargetDatabase.Trim().ToLowerInvariant() -eq $productionName.Trim().ToLowerInvariant()
    if ($sameEndpoint -or $sameDatabaseName) {
        throw 'Restore refused: the target matches the configured production database endpoint or database name.'
    }

    $archivePath = (Resolve-Path -LiteralPath $BackupFile -ErrorAction Stop).Path
    $checksumPath = "$archivePath.sha256"
    if (-not (Test-Path -LiteralPath $checksumPath -PathType Leaf)) {
        throw 'Required SHA-256 sidecar is missing; the archive was not restored.'
    }
    $checksumRecord = (Get-Content -LiteralPath $checksumPath -Raw).Trim()
    if ($checksumRecord -notmatch '^([A-Fa-f0-9]{64}) \*?(.+)$') {
        throw 'SHA-256 sidecar has an invalid format; the archive was not restored.'
    }
    if ($Matches[2] -cne [System.IO.Path]::GetFileName($archivePath)) {
        throw 'SHA-256 sidecar names a different archive; the archive was not restored.'
    }
    $expectedHash = $Matches[1].ToLowerInvariant()
    $actualHash = (Get-FileHash -LiteralPath $archivePath -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actualHash -cne $expectedHash) {
        throw 'SHA-256 verification failed; the archive was not restored.'
    }

    $pgRestore = Resolve-PostgresProgram $PgRestorePath 'pg_restore'
    $psql = Resolve-PostgresProgram $PsqlPath 'psql'
    & $pgRestore --list --no-password $archivePath | Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw "pg_restore --list rejected the archive with exit code $LASTEXITCODE."
    }

    $connectionArguments = @(
        '--host', $targetHost,
        '--port', [string]$targetPort,
        '--username', $targetUser,
        '--dbname', $TargetDatabase
    )
    $emptyTargetQuery = @'
SELECT (
    (SELECT count(*) FROM pg_class c
     JOIN pg_namespace n ON n.oid = c.relnamespace
     WHERE n.nspname NOT IN ('pg_catalog', 'information_schema')
       AND n.nspname NOT LIKE 'pg_toast%'
       AND c.relkind IN ('r', 'p', 'v', 'm', 'S', 'f'))
    +
    (SELECT count(*) FROM pg_namespace
     WHERE nspname NOT IN ('pg_catalog', 'information_schema', 'public')
       AND nspname NOT LIKE 'pg_toast%')
    +
    (SELECT count(*) FROM pg_proc p
     JOIN pg_namespace n ON n.oid = p.pronamespace
     WHERE n.nspname = 'public')
    +
    (SELECT count(*) FROM pg_type t
     JOIN pg_namespace n ON n.oid = t.typnamespace
     WHERE n.nspname = 'public'
       AND NOT EXISTS (SELECT 1 FROM pg_type base WHERE base.typarray = t.oid))
    +
    (SELECT count(*) FROM pg_collation c
     JOIN pg_namespace n ON n.oid = c.collnamespace
     WHERE n.nspname = 'public')
    +
    (SELECT count(*) FROM pg_operator o
     JOIN pg_namespace n ON n.oid = o.oprnamespace
     WHERE n.nspname = 'public')
    +
    (SELECT count(*) FROM pg_opclass o
     JOIN pg_namespace n ON n.oid = o.opcnamespace
     WHERE n.nspname = 'public')
    +
    (SELECT count(*) FROM pg_opfamily o
     JOIN pg_namespace n ON n.oid = o.opfnamespace
     WHERE n.nspname = 'public')
    +
    (SELECT count(*) FROM pg_conversion c
     JOIN pg_namespace n ON n.oid = c.connamespace
     WHERE n.nspname = 'public')
    +
    (SELECT count(*) FROM pg_extension WHERE extname <> 'plpgsql')
)::bigint;
'@
    $objectCountText = Invoke-Psql $psql $connectionArguments $emptyTargetQuery
    $objectCount = 0L
    if (-not [long]::TryParse($objectCountText, [ref]$objectCount)) {
        throw 'Could not verify that the recovery database is empty.'
    }
    if ($objectCount -ne 0) {
        throw 'Restore refused: the target database contains user relations or non-default schemas. Provision a new empty database.'
    }

    $restoreArguments = @(
        '--exit-on-error',
        '--single-transaction',
        '--no-owner',
        '--no-acl',
        '--no-password'
    ) + $connectionArguments + @($archivePath)
    & $pgRestore @restoreArguments
    if ($LASTEXITCODE -ne 0) {
        throw "pg_restore failed with exit code $LASTEXITCODE. The single-transaction restore was rolled back when supported by PostgreSQL."
    }

    $flywayQuery = "SELECT count(*)::text || ':' || count(*) FILTER (WHERE success = false)::text FROM public.flyway_schema_history;"
    $flywayState = Invoke-Psql $psql $connectionArguments $flywayQuery
    if ($flywayState -notmatch '^(\d+):(\d+)$') {
        throw 'Restore completed, but Flyway history is missing or has an invalid result. Inspect the recovery database before starting the application.'
    }
    $migrationCount = [long]$Matches[1]
    $failedMigrationCount = [long]$Matches[2]
    if ($migrationCount -lt 1 -or $failedMigrationCount -ne 0) {
        throw 'Restore completed, but Flyway history is missing, empty, or contains failed migrations. Inspect the recovery database before starting the application.'
    }

    Write-Output "Restore completed to the explicitly configured recovery database '$TargetDatabase'."
    Write-Output "SHA-256 verified; archive listed successfully; Flyway history contains $migrationCount migration record(s) and no failed records."
    Write-Output 'The restore role owns restored objects because ownership and ACL restoration were disabled.'
}
catch {
    Write-Error "PostgreSQL restore failed: $($_.Exception.Message)"
    exit 1
}
