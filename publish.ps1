# publish.ps1
# Runs unit tests first, and only if successful, bumps the version build, builds release APK,
# copies/renames it with version and build number, and uploads it to the local tablet API endpoint.

param(
    [string]$KeystorePath
)

$ErrorActionPreference = "Stop"
Set-Location -LiteralPath $PSScriptRoot

$moduleDir = Join-Path $PSScriptRoot "WallPanel-Nebula"
$gradleFile = Join-Path $moduleDir "build.gradle"
$keystoreFile = $KeystorePath

if ([string]::IsNullOrWhiteSpace($keystoreFile)) {
    $keystoreFile = $env:KEYSTORE_FILE
}

if ([string]::IsNullOrWhiteSpace($keystoreFile)) {
    $keystoreFile = Join-Path $moduleDir "wallpanel-release.keystore"
} elseif (-not [System.IO.Path]::IsPathRooted($keystoreFile)) {
    $keystoreFile = Join-Path $PSScriptRoot $keystoreFile
}

if (-not (Test-Path -LiteralPath $keystoreFile -PathType Leaf)) {
    throw "Release signing keystore not found at '$keystoreFile'. Pass -KeystorePath or set KEYSTORE_FILE to its path."
}

$env:KEYSTORE_FILE = (Resolve-Path -LiteralPath $keystoreFile).Path

Write-Host "Running JVM unit tests..." -ForegroundColor Cyan
& (Join-Path $PSScriptRoot "gradlew.bat") :WallPanel-Nebula:testDevDebugUnitTest

if ($LASTEXITCODE -ne 0) {
    Write-Error "Tests failed! Aborting release publishing."
    exit 1
}

Write-Host "Tests passed successfully!" -ForegroundColor Green

if (-not (Test-Path $gradleFile)) {
    Write-Error "Could not find $gradleFile"
    exit 1
}

Write-Host "Reading version details from $gradleFile..." -ForegroundColor Cyan
$content = Get-Content $gradleFile -Raw

if ($content -match 'def versionMajor = (\d+)') { $major = $Matches[1] }
if ($content -match 'def versionMinor = (\d+)') { $minor = $Matches[1] }
if ($content -match 'def versionPatch = (\d+)') { $patch = $Matches[1] }
if ($content -match 'def versionBuild = (\d+)') { $build = $Matches[1] }

$oldBuild = [int]$build
$newBuild = $oldBuild + 1

Write-Host "Current version: $major.$minor.$patch (Build $oldBuild)" -ForegroundColor Yellow
Write-Host "Bumping build number to $newBuild..." -ForegroundColor Green

$newContent = $content -replace "def versionBuild = $oldBuild", "def versionBuild = $newBuild"
$utf8NoBom = New-Object -TypeName System.Text.UTF8Encoding -ArgumentList $false
[System.IO.File]::WriteAllText($gradleFile, $newContent, $utf8NoBom)

$versionName = "$major.$minor.$patch.$newBuild"
$apkName = "WallPanel-Nebula-$versionName-release.apk"

Write-Host "Building release APK..." -ForegroundColor Cyan
& (Join-Path $PSScriptRoot "gradlew.bat") :WallPanel-Nebula:assembleProdRelease

if ($LASTEXITCODE -ne 0) {
    Write-Error "Release build failed. The build number was updated to $newBuild."
    exit 1
}

$releaseApkDir = Join-Path $moduleDir "build/outputs/apk/prod/release"
$sourceApks = @(Get-ChildItem -LiteralPath $releaseApkDir -Filter "*universal*.apk" -File)

if ($sourceApks.Count -ne 1) {
    throw "Expected one universal production release APK in '$releaseApkDir', found $($sourceApks.Count)."
}

$sourceApk = $sourceApks[0].FullName
$destDir = Join-Path $PSScriptRoot "dist"

if (-not (Test-Path $destDir)) {
    New-Item -ItemType Directory -Path $destDir | Out-Null
}

$destPath = Join-Path $destDir $apkName

Copy-Item -LiteralPath $sourceApk -Destination $destPath -Force
Write-Host "SUCCESS! Release APK published to: $destPath" -ForegroundColor Green

# Upload APK to local tablet control API
$baseUrl = "http://tablet-control-api.home.lan/"
Write-Host "Uploading APK to $baseUrl..." -ForegroundColor Cyan
try {
    Invoke-RestMethod `
        -Uri "$($baseUrl.TrimEnd('/'))/api/apks" `
        -Method Post `
        -Form @{ file = Get-Item -LiteralPath $destPath }
    Write-Host "APK successfully uploaded to tablet control API!" -ForegroundColor Green
} catch {
    Write-Warning "Failed to upload APK to tablet control API: $_"
}
