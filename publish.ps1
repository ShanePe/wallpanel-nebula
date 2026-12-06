# publish.ps1
# Runs unit tests first, and only if successful, bumps the version build, builds release APK,
# commits and pushes the version bump, copies/renames the APK, and uploads it to the tablet API.

param(
    [string]$KeystorePath,
    [System.Security.SecureString]$KeystorePassword
)

$ErrorActionPreference = "Stop"
Set-Location -LiteralPath $PSScriptRoot

$originalKeystorePasswordEntry = Get-Item Env:KEYSTORE_PASSWORD -ErrorAction SilentlyContinue
$hadOriginalKeystorePassword = $null -ne $originalKeystorePasswordEntry
$originalKeystorePassword = $null
if ($hadOriginalKeystorePassword) {
    $originalKeystorePassword = $originalKeystorePasswordEntry.Value
}

try {
    if (($null -eq $KeystorePassword -or $KeystorePassword.Length -eq 0) -and
        [string]::IsNullOrWhiteSpace($env:KEYSTORE_PASSWORD)) {
        $KeystorePassword = Read-Host "Keystore password" -AsSecureString
    }

    if ($null -ne $KeystorePassword -and $KeystorePassword.Length -gt 0) {
        $passwordPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($KeystorePassword)
        try {
            $env:KEYSTORE_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($passwordPointer)
        } finally {
            [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($passwordPointer)
        }
    }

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

    if ([string]::IsNullOrWhiteSpace($env:KEYSTORE_PASSWORD)) {
        throw "No keystore password was provided. Pass -KeystorePassword or enter it at the prompt."
    }

    $keyAlias = $env:KEY_ALIAS
    if ([string]::IsNullOrWhiteSpace($keyAlias)) {
        $keyAlias = "wallpanel"
    }

    $keytoolCommand = Get-Command keytool.exe -ErrorAction SilentlyContinue
    $keytoolPath = $null
    if ($keytoolCommand) {
        $keytoolPath = $keytoolCommand.Source
    } elseif (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
        $candidate = Join-Path $env:JAVA_HOME "bin\keytool.exe"
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            $keytoolPath = $candidate
        }
    }

    if ([string]::IsNullOrWhiteSpace($keytoolPath)) {
        $javaCommand = Get-Command java.exe -ErrorAction SilentlyContinue
        if ($javaCommand) {
            $candidate = Join-Path (Split-Path -Parent $javaCommand.Source) "keytool.exe"
            if (Test-Path -LiteralPath $candidate -PathType Leaf) {
                $keytoolPath = $candidate
            }
        }
    }

    if ([string]::IsNullOrWhiteSpace($keytoolPath)) {
        throw "Could not find keytool.exe. Ensure the JDK used by Gradle is available on PATH or through JAVA_HOME."
    }

    & $keytoolPath -list -keystore $env:KEYSTORE_FILE -alias $keyAlias -storepass:env KEYSTORE_PASSWORD
    if ($LASTEXITCODE -ne 0) {
        throw "Keystore validation failed. Check KEYSTORE_PASSWORD, KEY_ALIAS, and the selected keystore. No build number was changed."
    }

    Write-Host "Running JVM unit tests..." -ForegroundColor Cyan
    & (Join-Path $PSScriptRoot "gradlew.bat") :WallPanel-Nebula:testDevDebugUnitTest

    if ($LASTEXITCODE -ne 0) {
        throw "Tests failed! Aborting release publishing."
    }

    Write-Host "Tests passed successfully!" -ForegroundColor Green

    if (-not (Test-Path $gradleFile)) {
        throw "Could not find $gradleFile"
    }

    $gradleRelativePath = "WallPanel-Nebula/build.gradle"
    $repoRoot = & git rev-parse --show-toplevel
    if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($repoRoot)) {
        throw "Could not locate the Git repository. The release version bump cannot be committed."
    }

    $remoteHead = @(& git ls-remote --symref origin HEAD 2>$null)
    if ($LASTEXITCODE -ne 0) {
        throw "Could not determine the default branch for remote 'origin'. Check the remote and your network connection."
    }

    $defaultBranchRef = @($remoteHead | Where-Object { $_ -match '^ref:\s+refs/heads/\S+\s+HEAD$' })
    if ($defaultBranchRef.Count -ne 1) {
        throw "Remote 'origin' did not report a default branch."
    }

    $defaultBranch = [regex]::Match($defaultBranchRef[0], '^ref:\s+refs/heads/(\S+)\s+HEAD$').Groups[1].Value
    $currentBranch = & git branch --show-current
    if ($LASTEXITCODE -ne 0 -or $currentBranch -cne $defaultBranch) {
        throw "Check out the default branch '$defaultBranch' before publishing so the version bump is pushed to the correct branch."
    }

    $existingVersionDiff = @(& git diff --unified=0 -- $gradleRelativePath)
    if ($LASTEXITCODE -ne 0) {
        throw "Could not inspect changes to the version file."
    }

    $changedVersionLines = @($existingVersionDiff | Where-Object {
        $_ -match '^[+-]' -and $_ -notmatch '^(---|\+\+\+)'
    })
    if ($changedVersionLines.Count -gt 0) {
        $removedBuildLines = @($changedVersionLines | Where-Object { $_ -match '^-def versionBuild = \d+.*$' })
        $addedBuildLines = @($changedVersionLines | Where-Object { $_ -match '^\+def versionBuild = \d+.*$' })
        if ($changedVersionLines.Count -ne 2 -or $removedBuildLines.Count -ne 1 -or $addedBuildLines.Count -ne 1) {
            throw "The version file has changes beyond a prior build-number bump. Commit or discard them before publishing."
        }

        $removedBuildSuffix = [regex]::Replace($removedBuildLines[0], '^-def versionBuild = \d+', '')
        $addedBuildSuffix = [regex]::Replace($addedBuildLines[0], '^\+def versionBuild = \d+', '')
        if ($removedBuildSuffix -cne $addedBuildSuffix) {
            throw "The version file has changes beyond a prior build-number bump. Commit or discard them before publishing."
        }
    }

    & git diff --cached --quiet -- $gradleRelativePath
    if ($LASTEXITCODE -ne 0) {
        throw "The version file already has staged changes. Commit or unstage them before publishing."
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
        $releaseExitCode = $LASTEXITCODE
        $currentContent = Get-Content $gradleFile -Raw
        if ($currentContent -ceq $newContent) {
            [System.IO.File]::WriteAllText($gradleFile, $content, $utf8NoBom)
            throw "Release build failed (exit code $releaseExitCode). Restored the build number to $oldBuild."
        }
        throw "Release build failed (exit code $releaseExitCode), and build.gradle changed during the build. The file was left untouched."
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

    Write-Host "Committing and pushing version bump..." -ForegroundColor Cyan
    & git add -- $gradleRelativePath
    if ($LASTEXITCODE -ne 0) {
        throw "Could not stage the version bump. The release APK was built, but the version bump was not committed."
    }

    & git commit --only -m "Bump release version to $versionName" -- $gradleRelativePath
    if ($LASTEXITCODE -ne 0) {
        throw "Could not commit the version bump. The release APK was built, but the version bump remains uncommitted."
    }

    & git push origin "HEAD:refs/heads/$defaultBranch"
    if ($LASTEXITCODE -ne 0) {
        throw "The version bump was committed locally but could not be pushed. Run 'git push' to retry."
    }
    Write-Host "Version bump committed and pushed successfully." -ForegroundColor Green

    # Upload APK to local tablet control API
    $baseUrl = "http://tablet-control-api.home.lan/"
    Write-Host "Uploading APK to $baseUrl..." -ForegroundColor Cyan
    try {
        Add-Type -AssemblyName System.Net.Http
        $httpClient = New-Object -TypeName System.Net.Http.HttpClient
        $multipartContent = New-Object -TypeName System.Net.Http.MultipartFormDataContent
        $fileStream = [System.IO.File]::OpenRead($destPath)
        $fileContent = New-Object -TypeName System.Net.Http.StreamContent -ArgumentList $fileStream
        $fileContent.Headers.ContentType = New-Object -TypeName System.Net.Http.Headers.MediaTypeHeaderValue -ArgumentList "application/vnd.android.package-archive"
        $multipartContent.Add($fileContent, "file", [System.IO.Path]::GetFileName($destPath))
        $response = $httpClient.PostAsync("$($baseUrl.TrimEnd('/'))/api/apks", $multipartContent).GetAwaiter().GetResult()
        $response.EnsureSuccessStatusCode()
        Write-Host "APK successfully uploaded to tablet control API!" -ForegroundColor Green
    } catch {
        Write-Warning "Failed to upload APK to tablet control API: $_"
    } finally {
        if ($response) { $response.Dispose() }
        if ($multipartContent) { $multipartContent.Dispose() }
        if ($fileStream) { $fileStream.Dispose() }
        if ($httpClient) { $httpClient.Dispose() }
    }
} finally {
    if ($hadOriginalKeystorePassword) {
        $env:KEYSTORE_PASSWORD = $originalKeystorePassword
    } else {
        Remove-Item Env:KEYSTORE_PASSWORD -ErrorAction SilentlyContinue
    }
}
