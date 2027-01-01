[CmdletBinding()]
param(
    [string]$BackupDirectory,
    [ValidateRange(1, 36500)]
    [int]$RetentionDays = 14,
    [string]$PgDumpPath,
    [string]$PgRestorePath
)

$ErrorActionPreference = 'Stop'
$createdPaths = New-Object System.Collections.Generic.List[string]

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

try {
    $dbHost = Get-RequiredEnvironmentValue 'DB_HOST'
    $dbName = Get-RequiredEnvironmentValue 'DB_NAME'
    $dbUser = Get-RequiredEnvironmentValue 'DB_USERNAME'
    $dbPort = Get-PostgresPort 'DB_PORT' 5432
    $passfile = Get-PostgresPassfilePath
    if ([string]::IsNullOrWhiteSpace($BackupDirectory)) {
        $BackupDirectory = $env:BACKUP_DIRECTORY
    }
    if ([string]::IsNullOrWhiteSpace($BackupDirectory)) {
        throw 'Specify -BackupDirectory or set BACKUP_DIRECTORY to a protected directory outside the repository.'
    }
    if (-not $PSBoundParameters.ContainsKey('RetentionDays') -and
        -not [string]::IsNullOrWhiteSpace($env:BACKUP_RETENTION_DAYS)) {
        $configuredRetention = 0
        if (-not [int]::TryParse($env:BACKUP_RETENTION_DAYS, [ref]$configuredRetention) -or
            $configuredRetention -lt 1 -or $configuredRetention -gt 36500) {
            throw 'BACKUP_RETENTION_DAYS must be an integer from 1 through 36500.'
        }
        $RetentionDays = $configuredRetention
    }

    $null = $passfile
    $backupDirectoryPath = [System.IO.Path]::GetFullPath($BackupDirectory)
    $null = New-Item -ItemType Directory -Path $backupDirectoryPath -Force
    $pgDump = Resolve-PostgresProgram $PgDumpPath 'pg_dump'
    $pgRestore = Resolve-PostgresProgram $PgRestorePath 'pg_restore'

    $safeDbName = ($dbName -replace '[^A-Za-z0-9_-]', '_')
    if ($safeDbName.Length -gt 63) {
        $safeDbName = $safeDbName.Substring(0, 63)
    }
    if ([string]::IsNullOrWhiteSpace($safeDbName)) {
        throw 'DB_NAME cannot be converted to a safe backup filename.'
    }
    $timestamp = [DateTime]::UtcNow.ToString("yyyyMMdd'T'HHmmssfff'Z'")
    $baseName = "embedded-widget-$safeDbName-$timestamp"
    $archivePath = Join-Path $backupDirectoryPath "$baseName.dump"
    $partialPath = "$archivePath.partial"
    $checksumPath = "$archivePath.sha256"
    if ((Test-Path -LiteralPath $archivePath) -or (Test-Path -LiteralPath $checksumPath)) {
        throw 'A backup with the generated timestamp already exists; retry after the next timestamp interval.'
    }
    $createdPaths.Add($partialPath)

    $dumpArguments = @(
        '--format=custom',
        '--no-password',
        '--host', $dbHost,
        '--port', [string]$dbPort,
        '--username', $dbUser,
        '--file', $partialPath,
        $dbName
    )
    & $pgDump @dumpArguments
    if ($LASTEXITCODE -ne 0) {
        throw "pg_dump failed with exit code $LASTEXITCODE."
    }
    if (-not (Test-Path -LiteralPath $partialPath -PathType Leaf)) {
        throw 'pg_dump reported success but did not create an archive.'
    }

    & $pgRestore --list --no-password $partialPath | Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw "pg_restore --list rejected the archive with exit code $LASTEXITCODE."
    }

    Move-Item -LiteralPath $partialPath -Destination $archivePath
    $createdPaths.Remove($partialPath) | Out-Null
    $createdPaths.Add($archivePath)
    $hash = (Get-FileHash -LiteralPath $archivePath -Algorithm SHA256).Hash.ToLowerInvariant()
    $createdPaths.Add($checksumPath)
    [System.IO.File]::WriteAllText(
        $checksumPath,
        "$hash *$([System.IO.Path]::GetFileName($archivePath))`r`n",
        [System.Text.Encoding]::ASCII)

    $cutoff = [DateTime]::UtcNow.AddDays(-$RetentionDays)
    $generatedBackupPattern = '^embedded-widget-[A-Za-z0-9_-]+-\d{8}T\d{9}Z\.dump$'
    foreach ($oldBackup in Get-ChildItem -LiteralPath $backupDirectoryPath -File) {
        if ($oldBackup.Name -match $generatedBackupPattern -and $oldBackup.LastWriteTimeUtc -lt $cutoff) {
            $oldChecksum = "$($oldBackup.FullName).sha256"
            if (-not (Test-Path -LiteralPath $oldChecksum -PathType Leaf)) {
                Write-Warning "Retention skipped $($oldBackup.Name): checksum sidecar is missing."
                continue
            }
            $oldChecksumRecord = (Get-Content -LiteralPath $oldChecksum -Raw).Trim()
            if ($oldChecksumRecord -notmatch '^([A-Fa-f0-9]{64}) \*?(.+)$') {
                Write-Warning "Retention skipped $($oldBackup.Name): checksum sidecar is invalid."
                continue
            }
            $expectedOldHash = $Matches[1].ToLowerInvariant()
            $recordedOldName = $Matches[2]
            if ($recordedOldName -cne $oldBackup.Name) {
                Write-Warning "Retention skipped $($oldBackup.Name): checksum sidecar names a different archive."
                continue
            }
            $actualOldHash = (Get-FileHash -LiteralPath $oldBackup.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
            if ($actualOldHash -cne $expectedOldHash) {
                Write-Warning "Retention skipped $($oldBackup.Name): checksum verification failed."
                continue
            }
            & $pgRestore --list --no-password $oldBackup.FullName | Out-Null
            if ($LASTEXITCODE -ne 0) {
                Write-Warning "Retention skipped $($oldBackup.Name): pg_restore --list rejected the archive."
                continue
            }
            Remove-Item -LiteralPath $oldBackup.FullName
            Remove-Item -LiteralPath $oldChecksum
        }
    }

    Write-Output "Backup verified: $archivePath"
    Write-Output "SHA-256: $hash"
    Write-Output "Retention applied: $RetentionDays days; only checksum-verified, listable application archives were eligible."
}
catch {
    foreach ($path in $createdPaths) {
        if (Test-Path -LiteralPath $path -PathType Leaf) {
            Remove-Item -LiteralPath $path -Force -ErrorAction SilentlyContinue
        }
    }
    Write-Error "PostgreSQL backup failed: $($_.Exception.Message)"
    exit 1
}
