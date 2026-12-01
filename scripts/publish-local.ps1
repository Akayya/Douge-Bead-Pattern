# Copy a built APK into the Baidu Netdisk "sync space" folder, so the desktop client uploads it.
# Only the APK (and optional release notes) are copied - never the project root, which holds
# keystore.properties and the .jks signing key.
#
# Usage:
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\publish-local.ps1
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\publish-local.ps1 -Version 0.6.37 -IncludeNotes
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\publish-local.ps1 -SyncDir 'D:\BaiduSync\Douge'
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\publish-local.ps1 -DryRun
#
# NOTE: keep this file ASCII-only - Windows PowerShell 5.1 reads un-BOM'd UTF-8 as ANSI.
param(
    [string]$Version = '',
    [string]$SyncDir = '',
    [switch]$IncludeNotes,
    [switch]$DryRun
)
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot

if (-not $Version) {
    $gradle = Join-Path $root 'app\build.gradle.kts'
    $m = Select-String -Path $gradle -Pattern 'versionName\s*=\s*"([^"]+)"' | Select-Object -First 1
    if (-not $m) { throw "Cannot read versionName from $gradle" }
    $Version = $m.Matches[0].Groups[1].Value
}

$apk = Join-Path $root "dist\Douge-$Version.apk"
if (-not (Test-Path $apk)) {
    throw "APK not found: $apk`nBuild it first: .\gradlew.bat :app:assembleRelease, then copy the APK to dist."
}

$items = @($apk)
if ($IncludeNotes) {
    $notes = Join-Path $root "dist\release-notes-$Version.md"
    if (Test-Path $notes) { $items += $notes } else { Write-Warning "release notes not found: $notes" }
}

$explicitDir = $PSBoundParameters.ContainsKey('SyncDir')
if (-not $SyncDir) {
    $SyncDir = Join-Path $env:USERPROFILE 'BaiduNetdiskWorkspace\Douge\releases'
}

if ($DryRun) {
    Write-Host "[dry-run] version $Version"
    foreach ($f in $items) {
        Write-Host ("  copy {0} -> {1}" -f (Split-Path -Leaf $f), $SyncDir)
    }
    return
}

if (-not $explicitDir) {
    $workspace = Join-Path $env:USERPROFILE 'BaiduNetdiskWorkspace'
    if (-not (Test-Path $workspace)) {
        throw "Sync space not found: $workspace`nEnable 'Sync Space' in the Baidu Netdisk client and point it at that folder,`nor pass -SyncDir <your sync folder>."
    }
}

New-Item -ItemType Directory -Force -Path $SyncDir | Out-Null

foreach ($f in $items) {
    $dest = Join-Path $SyncDir (Split-Path -Leaf $f)
    Copy-Item -LiteralPath $f -Destination $dest -Force
    $size = (Get-Item -LiteralPath $dest).Length
    $hash = (Get-FileHash -LiteralPath $dest -Algorithm SHA256).Hash.ToLower()
    Write-Host ("  {0}  {1:N0} B  SHA-256 {2}" -f (Split-Path -Leaf $f), $size, $hash)
}

Write-Host ""
Write-Host "Saved to: $SyncDir"
Write-Host "The Netdisk client uploads it automatically. Share links must be created or updated manually."
