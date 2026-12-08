param(
    [string]$SourceDir = '',
    [string]$ArtifactDir = '',
    [ValidateSet('release', 'snapshot')][string]$Type = 'release'
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
if (-not $SourceDir) { $SourceDir = Join-Path $root 'Bootstrap/build/libs' }
if (-not $ArtifactDir) { $ArtifactDir = Join-Path $root 'work/ci-artifacts' }
$info = Get-Content -LiteralPath (Join-Path $root 'build.info.json') -Raw -Encoding UTF8 | ConvertFrom-Json
$targets = @($info.game_versions | ForEach-Object { [pscustomobject]@{ minecraft=$_; fabricLoader='0.19.5'; java=25 } })
$version = "$($info.release_version)$(if ($Type -eq 'snapshot') { '-SNAPSHOT' })"
$names = @($targets | ForEach-Object { "$($info.mod_name)_$($info.edition)-$version-mc$($_.minecraft).jar" })
if (-not $info.release_version -or $names.Count -eq 0) { throw 'Release version or Fabric targets are missing' }
foreach ($name in $names) {
    if (-not (Test-Path -LiteralPath (Join-Path $SourceDir $name) -PathType Leaf)) { throw "Missing Fabric artifact: $name" }
}
if (Test-Path -LiteralPath $ArtifactDir) { throw "Use a fresh staging directory: $ArtifactDir" }
New-Item -ItemType Directory -Path $ArtifactDir | Out-Null
foreach ($name in $names) { Copy-Item -LiteralPath (Join-Path $SourceDir $name) -Destination (Join-Path $ArtifactDir $name) }
& (Join-Path $PSScriptRoot 'Get-PublishInfo.ps1') -ArtifactDir $ArtifactDir -Type $Type
