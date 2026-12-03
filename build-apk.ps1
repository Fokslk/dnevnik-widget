# Builds the debug APK and copies it to dist\DnevnikWidget-debug.apk.
# Usage: powershell -ExecutionPolicy Bypass -File .\build-apk.ps1

$ErrorActionPreference = "Stop"
$project = $PSScriptRoot

# The default java on this machine points to a JDK installed at a drive root,
# which breaks the Kotlin DSL compiler. Prefer a normal JDK if it exists.
$jdk = "E:\jdk21"
if (Test-Path (Join-Path $jdk "bin\java.exe")) {
    $env:JAVA_HOME = $jdk
    $env:Path = "$jdk\bin;$env:Path"
}

& (Join-Path $project "gradlew.bat") assembleDebug
if ($LASTEXITCODE -ne 0) {
    throw "Gradle build failed with exit code $LASTEXITCODE"
}

$apk = Join-Path $project "app\build\outputs\apk\debug\app-debug.apk"
$dist = Join-Path $project "dist"
New-Item -ItemType Directory -Force -Path $dist | Out-Null
Copy-Item $apk (Join-Path $dist "DnevnikWidget-debug.apk") -Force

$file = Get-Item (Join-Path $dist "DnevnikWidget-debug.apk")
$hash = (Get-FileHash $file.FullName -Algorithm SHA256).Hash
"$hash  DnevnikWidget-debug.apk" |
    Set-Content -Path (Join-Path $dist "SHA256.txt") -Encoding ascii
Write-Host ""
Write-Host "APK: $($file.FullName)"
Write-Host "Size: $([math]::Round($file.Length / 1MB, 2)) MB"
Write-Host "SHA256: $hash"
