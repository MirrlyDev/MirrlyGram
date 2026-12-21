param(
    [string]$Tag = "",
    [string]$Title = "",
    [string]$Summary = "",
    [string]$NotesFile = "",
    [string]$ReleaseDir = "",
    [switch]$Wait,
    [switch]$Rescan,
    [switch]$Publish,
    [switch]$DryRun
)

$ErrorActionPreference = "Stop"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$ScriptPath = Join-Path $PSScriptRoot "virustotal_release.py"

$PyArgs = @($ScriptPath)
if ($ReleaseDir) { $PyArgs += @("--release-dir", $ReleaseDir) }
if ($Tag) { $PyArgs += @("--tag", $Tag) }
if ($Title) { $PyArgs += @("--title", $Title) }
if ($Summary) { $PyArgs += @("--summary", $Summary) }
if ($NotesFile) { $PyArgs += @("--notes-file", $NotesFile) }
if ($Wait) { $PyArgs += "--wait" }
if ($Rescan) { $PyArgs += "--rescan" }
if ($Publish) { $PyArgs += "--publish" }
if ($DryRun) { $PyArgs += "--dry-run" }

$PyLauncher = Get-Command py -ErrorAction SilentlyContinue
if ($PyLauncher) {
    & $PyLauncher.Source -3 @PyArgs
    exit $LASTEXITCODE
}

$PythonCmd = Get-Command python -ErrorAction SilentlyContinue | Where-Object { $_.Source -notlike "*\WindowsApps\*" } | Select-Object -First 1
if ($PythonCmd) {
    & $PythonCmd.Source @PyArgs
    exit $LASTEXITCODE
}

$Python3Cmd = Get-Command python3 -ErrorAction SilentlyContinue | Where-Object { $_.Source -notlike "*\WindowsApps\*" } | Select-Object -First 1
if ($Python3Cmd) {
    & $Python3Cmd.Source @PyArgs
    exit $LASTEXITCODE
}

Write-Error "Python 3 is not found in PATH."
exit 1
