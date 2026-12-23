[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Tag,
    [string]$Directory = 'build/deliveries'
)

$ErrorActionPreference = 'Stop'
$releaseJson = & gh release view $Tag --repo oh-jy/8dmusic-core --json assets,url
if ($LASTEXITCODE -ne 0) { throw 'Cannot read GitHub Release' }
$release = $releaseJson | ConvertFrom-Json
foreach ($name in @('app-release-no-asr.apk', 'all-fm-base64.txt', 'all-platforms-provider.jar', 'separation-model.zip', 'separation-model-hq5.zip', 'separation-model-fast.zip', 'asr-model.zip', 'inference-runtime.zip', 'jianpu-plugin-1.3.0.jar')) {
    $file = Get-Item -LiteralPath (Join-Path $Directory $name)
    $assets = @($release.assets | Where-Object name -EQ $name)
    if ($assets.Count -ne 1) { throw "Missing or duplicate release asset $name" }
    $hash = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($assets[0].size -ne $file.Length -or $assets[0].digest -ne "sha256:$hash") {
        throw "Release asset differs from local file $name"
    }
    "$name $($file.Length) SHA256 $hash"
}
$release.url
