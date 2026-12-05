# publish.ps1
# Runs unit tests first, and only if successful, bumps the version build, builds release APK,
# copies/renames it with version and build number, and uploads it to the local tablet API endpoint.

$ErrorActionPreference = "Stop"

Write-Host "Running JVM unit tests..." -ForegroundColor Cyan
./gradlew :WallPanel-Nebula:testDevDebugUnitTest

if ($LASTEXITCODE -ne 0) {
    Write-Error "Tests failed! Aborting release publishing."
    exit 1
}

Write-Host "Tests passed successfully!" -ForegroundColor Green

$gradleFile = "WallPanel-Nebula/build.gradle"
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
Set-Content -Path $gradleFile -Value $newContent -NoNewline

$versionName = "$major.$minor.$patch.$newBuild"
$apkName = "WallPanel-Nebula-$versionName-release.apk"

Write-Host "Building release APK..." -ForegroundColor Cyan
./gradlew :WallPanel-Nebula:assembleRelease

$sourceApk = "WallPanel-Nebula/build/outputs/apk/release/WallPanel-Nebula-release.apk"
$destDir = "dist"

if (-not (Test-Path $destDir)) {
    New-Item -ItemType Directory -Path $destDir | Out-Null
}

$destPath = Join-Path $destDir $apkName

if (Test-Path $sourceApk) {
    Copy-Item $sourceApk -Destination $destPath -Force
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
} else {
    Write-Warning "Could not find built APK at $sourceApk, but build completed."
}
