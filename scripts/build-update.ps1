<#
.SYNOPSIS
    Bumps Android versionCode/versionName, runs tests, builds the APK, and writes a versioned release copy.

.EXAMPLE
    .\scripts\build-update.ps1
    .\scripts\build-update.ps1 -VersionName "1.4" -UpdateWebApk
    .\scripts\build-update.ps1 -VersionCode 5 -VersionName "1.4" -BuildType release
#>
param(
    [int]$VersionCode = 0,
    [string]$VersionName = "",
    [ValidateSet("debug", "release")]
    [string]$BuildType = "debug",
    [switch]$UpdateWebApk,
    [switch]$SkipTests
)

$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$gradleFile = Join-Path $repoRoot "app\build.gradle.kts"
if (-not (Test-Path $gradleFile)) {
    throw "Could not find $gradleFile"
}

$content = [System.IO.File]::ReadAllText($gradleFile)

$codeMatch = [regex]::Match($content, '(?m)^(\s*versionCode\s*=\s*)(\d+)(\s*)$')
$nameMatch = [regex]::Match($content, '(?m)^(\s*versionName\s*=\s*")([^"]+)("\s*)$')
if (-not $codeMatch.Success -or -not $nameMatch.Success) {
    throw "Could not locate versionCode / versionName in $gradleFile"
}

$currentCode = [int]$codeMatch.Groups[2].Value
$currentName = $nameMatch.Groups[2].Value

$nextCode = if ($VersionCode -gt 0) { $VersionCode } else { $currentCode + 1 }
if ($nextCode -le $currentCode) {
    throw "New versionCode ($nextCode) must be greater than current versionCode ($currentCode)."
}

if ([string]::IsNullOrWhiteSpace($VersionName)) {
    $parts = $currentName -split '\.'
    if ($parts.Length -ge 2 -and ($parts[-1] -match '^\d+$')) {
        $last = [int]$parts[-1] + 1
        $parts[-1] = "$last"
        $nextName = ($parts -join '.')
    } else {
        $nextName = "$currentName.$nextCode"
    }
} else {
    $nextName = $VersionName.Trim()
}

Write-Host "Bumping version: v$currentName (build $currentCode) -> v$nextName (build $nextCode)" -ForegroundColor Cyan

$updated = [regex]::Replace($content, '(?m)^(\s*versionCode\s*=\s*)\d+(\s*)$', "`${1}$nextCode`${2}", 1)
$updated = [regex]::Replace($updated, '(?m)^(\s*versionName\s*=\s*")[^"]+("\s*)$', "`${1}$nextName`${2}", 1)
[System.IO.File]::WriteAllText($gradleFile, $updated)

Push-Location $repoRoot
try {
    $tasks = @()
    if (-not $SkipTests) { $tasks += "testDebugUnitTest" }
    $tasks += if ($BuildType -eq "release") { "assembleRelease" } else { "assembleDebug" }

    Write-Host "Running Gradle: $($tasks -join ' ')" -ForegroundColor Cyan
    & .\gradlew.bat @tasks
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle build failed with exit code $LASTEXITCODE"
    }

    $apkRel = if ($BuildType -eq "release") {
        "app\build\outputs\apk\release\app-release.apk"
    } else {
        "app\build\outputs\apk\debug\app-debug.apk"
    }
    $apkPath = Join-Path $repoRoot $apkRel
    if (-not (Test-Path $apkPath)) {
        throw "Expected APK not found at $apkPath"
    }

    $releasesDir = Join-Path $repoRoot "build\releases"
    New-Item -ItemType Directory -Force -Path $releasesDir | Out-Null
    $safeName = ($nextName -replace '[^a-zA-Z0-9._-]+', '-')
    $versionedApk = Join-Path $releasesDir "alynpos-v$safeName-build$nextCode.apk"
    Copy-Item -Path $apkPath -Destination $versionedApk -Force

    $fileInfo = Get-Item $versionedApk
    $sizeMb = [Math]::Round($fileInfo.Length / 1MB, 2)
    $sha256 = (Get-FileHash -Path $versionedApk -Algorithm SHA256).Hash.ToLower()

    if ($UpdateWebApk) {
        $webPublicApk = Join-Path (Split-Path -Parent $repoRoot) "AlynPOS-Web\public\alynpos.apk"
        if (Test-Path (Split-Path -Parent $webPublicApk)) {
            Copy-Item -Path $versionedApk -Destination $webPublicApk -Force
            Write-Host "Copied to web portal direct link: $webPublicApk" -ForegroundColor Green
        } else {
            Write-Warning "Web portal directory not found at $webPublicApk; skipped copy."
        }
    }

    Write-Host ""
    Write-Host "=== Release Build Ready ===" -ForegroundColor Green
    Write-Host "Version     : v$nextName (build $nextCode)"
    Write-Host "APK File    : $versionedApk"
    Write-Host "Size        : $sizeMb MB ($($fileInfo.Length) bytes)"
    Write-Host "SHA-256     : $sha256"
    Write-Host "Next step   : Upload this APK on https://alynpos-owner-portal.vercel.app/control"
    if ($UpdateWebApk) {
        Write-Host "              (and redeploy AlynPOS-Web so /alynpos.apk serves v$nextName)."
    }
} finally {
    Pop-Location
}
