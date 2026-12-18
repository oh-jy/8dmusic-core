[CmdletBinding()]
param(
    [string]$Output = ''
)

$ErrorActionPreference = 'Stop'

$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$env:JAVA_HOME = "$env:USERPROFILE\AppData\Local\mise\installs\java\corretto-21.0.12.8.1"
$env:ANDROID_HOME = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { 'D:\temp\tools\android-sdk' }
$gradle = 'D:\temp\tools\gradle-8.14.3\bin\gradle.bat'
$buildTools = Get-ChildItem -LiteralPath (Join-Path $env:ANDROID_HOME 'build-tools') -Directory |
    Sort-Object Name -Descending | Select-Object -First 1
$d8 = Join-Path $buildTools.FullName 'd8.bat'
$androidJar = Join-Path $env:ANDROID_HOME 'platforms\android-34\android.jar'
if (-not (Test-Path -LiteralPath $d8)) { throw "d8 not found: $d8" }
if (-not (Test-Path -LiteralPath $androidJar)) { throw "android.jar not found: $androidJar" }

& $gradle --project-dir $PSScriptRoot jar --console=plain
if ($LASTEXITCODE -ne 0) { throw "Gradle jar failed: $LASTEXITCODE" }
$classesJar = Join-Path $PSScriptRoot 'build\libs\jianpu-plugin.jar'
if (-not (Test-Path -LiteralPath $classesJar)) { throw "Plugin classes jar not found: $classesJar" }

$dexDir = Join-Path $PSScriptRoot 'build\dex-out'
$staging = Join-Path $PSScriptRoot 'build\package'
$deliveries = Join-Path $PSScriptRoot 'build\deliveries'
foreach ($target in @($dexDir, $staging)) {
    $full = [System.IO.Path]::GetFullPath($target)
    if (-not $full.StartsWith([System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot 'build')), [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing to clean outside plugin build directory: $full"
    }
    if (Test-Path -LiteralPath $full) { Remove-Item -LiteralPath $full -Recurse -Force }
}
New-Item -ItemType Directory -Force -Path $dexDir, $staging, $deliveries | Out-Null

& $d8 --min-api 24 --lib $androidJar --output $dexDir $classesJar
if ($LASTEXITCODE -ne 0) { throw "d8 failed: $LASTEXITCODE" }

New-Item -ItemType Directory -Force -Path (Join-Path $staging 'assets') | Out-Null
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'jianpu.json') -Destination (Join-Path $staging 'jianpu.json')
Copy-Item -LiteralPath (Join-Path $dexDir 'classes.dex') -Destination (Join-Path $staging 'classes.dex')
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'assets\nmp.onnx') -Destination (Join-Path $staging 'assets\nmp.onnx')
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'assets\LICENSE-BASIC-PITCH.txt') -Destination (Join-Path $staging 'assets\LICENSE-BASIC-PITCH.txt')

$unsigned = Join-Path $PSScriptRoot 'build\jianpu-plugin-unsigned.jar'
if (Test-Path -LiteralPath $unsigned) { Remove-Item -LiteralPath $unsigned -Force }
$jar = Join-Path $env:JAVA_HOME 'bin\jar.exe'
& $jar --create --file $unsigned -C $staging .
if ($LASTEXITCODE -ne 0) { throw "jar failed: $LASTEXITCODE" }

$passwordFile = Join-Path $repo 'docs\signing\password.txt'
$keystore = Join-Path $repo 'docs\signing\8dmusic-native-release.jks'
if (-not (Test-Path -LiteralPath $passwordFile) -or -not (Test-Path -LiteralPath $keystore)) {
    throw "Release signing files missing: $passwordFile / $keystore"
}
$password = (Get-Content -LiteralPath $passwordFile -Raw).Trim()
$jarsigner = Join-Path $env:JAVA_HOME 'bin\jarsigner.exe'
& $jarsigner -keystore $keystore -storepass $password -keypass $password `
    -sigalg SHA256withRSA -digestalg SHA-256 $unsigned spatial8d
if ($LASTEXITCODE -ne 0) { throw "jarsigner failed: $LASTEXITCODE" }

$name = 'jianpu-plugin-1.2.0.jar'
$target = if ($Output) { $Output } else { Join-Path $deliveries $name }
Copy-Item -LiteralPath $unsigned -Destination $target -Force
$hash = (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLowerInvariant()
Get-Item -LiteralPath $target | Select-Object FullName, Length, LastWriteTime
Write-Output "SHA-256: $hash"
