<#
.SYNOPSIS
    Creates a private 25-year RSA production signing keystore (my-upload-key.jks) and a gitignored
    keystore.properties file locally, without storing passwords in chat, git, or shell history.
#>
$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$keystorePath = Join-Path $repoRoot "my-upload-key.jks"
$propsPath = Join-Path $repoRoot "keystore.properties"

if (Test-Path $keystorePath) {
    throw "Keystore already exists at $keystorePath. Refusing to overwrite an existing signing key."
}

Write-Host "=== Alyn's Poultry Supply POS — Release Keystore Setup ===" -ForegroundColor Cyan
Write-Host "This creates a permanent production signing key (valid ~27 years)."
Write-Host "IMPORTANT: Back up my-upload-key.jks + keystore.properties safely (e.g. encrypted USB/password manager)."
Write-Host "If you lose them, existing phones CANNOT update in place."
Write-Host ""

$securePass = Read-Host "Choose a keystore password (min 8 chars)" -AsSecureString
$secureConfirm = Read-Host "Confirm keystore password" -AsSecureString

$bstr1 = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($securePass)
$bstr2 = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureConfirm)
try {
    $pass1 = [Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr1)
    $pass2 = [Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr2)
    if ($pass1.Length -lt 8) { throw "Password must be at least 8 characters." }
    if ($pass1 -ne $pass2) { throw "Passwords do not match." }

    & keytool -genkeypair `
        -v `
        -keystore $keystorePath `
        -alias upload `
        -keyalg RSA `
        -keysize 4096 `
        -validity 10000 `
        -storepass $pass1 `
        -keypass $pass1 `
        -dname "CN=Alyn's Poultry Supply POS, O=Alyn's Poultry Supply, C=PH"
    if ($LASTEXITCODE -ne 0) {
        throw "keytool failed with exit code $LASTEXITCODE"
    }

    $escapedPath = $keystorePath.Replace('\', '/')
    $propsContent = @(
        "storeFile=$escapedPath"
        "storePassword=$pass1"
        "keyAlias=upload"
        "keyPassword=$pass1"
    ) -join "`n"
    [System.IO.File]::WriteAllText($propsPath, $propsContent + "`n")
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr1)
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr2)
    Remove-Variable pass1, pass2 -ErrorAction SilentlyContinue
}

Write-Host ""
Write-Host "Created (gitignored):" -ForegroundColor Green
Write-Host "  - $keystorePath"
Write-Host "  - $propsPath"
Write-Host ""
Write-Host "Next: run .\scripts\build-update.ps1 -BuildType release -UpdateWebApk" -ForegroundColor Cyan
