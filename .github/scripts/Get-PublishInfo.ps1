param(
    [string]$ArtifactDir = '',
    [ValidateSet('release', 'snapshot')][string]$Type = 'release'
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$info = Get-Content -LiteralPath (Join-Path $root 'build.info.json') -Raw -Encoding UTF8 | ConvertFrom-Json
$targets = @($info.game_versions | ForEach-Object { [pscustomobject]@{ minecraft=$_; fabricLoader='0.19.5'; java=25 } })
if (-not $info.release_version -or $targets.Count -eq 0) { throw 'Release version or Fabric targets are missing' }
if (@($targets | Group-Object minecraft | Where-Object Count -ne 1).Count -gt 0) { throw 'Duplicate Minecraft target' }

$isSnapshot = $Type -eq 'snapshot'
$archiveVersion = "$($info.release_version)$(if ($isSnapshot) { '-SNAPSHOT' })"
$runNumber = if ($env:GITHUB_RUN_NUMBER) { $env:GITHUB_RUN_NUMBER } else { 'local' }
$shortVersion = if ($isSnapshot) { "$($info.release_version)-s$runNumber" } else { $info.release_version }
$matrix = @($targets | ForEach-Object {
    [ordered]@{
        minecraft = $_.minecraft
        fabricLoader = $_.fabricLoader
        java = $_.java
        artifact = "$($info.mod_name)_$($info.edition)-$archiveVersion-mc$($_.minecraft).jar"
    }
})

if ($ArtifactDir) {
    if (-not (Test-Path -LiteralPath $ArtifactDir -PathType Container)) { throw "ArtifactDir not found: $ArtifactDir" }
    $expected = @($matrix | ForEach-Object { $_.artifact })
    $actual = @(Get-ChildItem -LiteralPath $ArtifactDir -File -Filter '*.jar' | ForEach-Object Name)
    $difference = @(Compare-Object -ReferenceObject $expected -DifferenceObject $actual)
    if ($difference.Count -gt 0) { throw "Fabric artifact set does not match exact targets: $($difference | Out-String)" }

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    foreach ($target in $matrix) {
        $path = Join-Path $ArtifactDir $target.artifact
        $archive = [System.IO.Compression.ZipFile]::OpenRead($path)
        try {
            $entries = @($archive.Entries | Where-Object FullName -eq 'fabric.mod.json')
            if ($entries.Count -ne 1) { throw "Missing or duplicate Fabric target metadata: $path" }
            $reader = [System.IO.StreamReader]::new($entries[0].Open(), [System.Text.Encoding]::UTF8)
            try { $metadata = $reader.ReadToEnd() | ConvertFrom-Json } finally { $reader.Dispose() }
            if ($metadata.id -cne 'cloudskinloader-bootstrap' -or $metadata.version -cne $archiveVersion -or @($metadata.depends.minecraft).Count -ne 1 -or $metadata.depends.minecraft -cne $target.minecraft -or $metadata.environment -cne 'client' -or $metadata.depends.java -cne '>=25' -or $metadata.depends.fabricloader -cne '>=0.19.5') {
                throw "Mislabeled Fabric target metadata: $path"
            }
            if (!$metadata.breaks -or @($metadata.breaks.PSObject.Properties).Count -ne 1 -or $metadata.breaks.'customskinloader-bootstrap' -cne '*') {
                throw "Missing exact old-ID conflict rule: $path"
            }
        } finally { $archive.Dispose() }
    }

    # 所有精确包完成验证后才生成索引，不能把首个包标成所有加载器/游戏版本通用。
    $downloads = [ordered]@{}
    $details = [ordered]@{}
    foreach ($target in $matrix) {
        $url = "https://csl.3-3.dev/mods/$($target.artifact)"
        $downloads[$target.minecraft] = $url
        $details[$target.minecraft] = [ordered]@{ Fabric = $url }
    }
    $suffix = if ($isSnapshot) { '-beta' } else { '' }
    $latest = [ordered]@{ version = $shortVersion; downloads = [ordered]@{ Fabric = $downloads }; launchermeta = @{} }
    $detail = [ordered]@{ version = $shortVersion; timestamp = [System.DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds(); details = $details }
    $encoding = [System.Text.UTF8Encoding]::new($false)
    [System.IO.File]::WriteAllText((Join-Path $ArtifactDir "latest$suffix.json"), ($latest | ConvertTo-Json -Depth 10), $encoding)
    [System.IO.File]::WriteAllText((Join-Path $ArtifactDir "detail$suffix.json"), ($detail | ConvertTo-Json -Depth 10), $encoding)
}

function Write-GithubOutput([string]$Name, $Value) {
    if (-not $env:GITHUB_OUTPUT) { return }
    if ($Value -is [array]) {
        $delimiter = "CSL_$([Guid]::NewGuid().ToString('N'))"
        "$Name<<$delimiter`n$($Value -join "`n")`n$delimiter" | Out-File -LiteralPath $env:GITHUB_OUTPUT -Append -Encoding UTF8
    } else {
        "$Name=$Value" | Out-File -LiteralPath $env:GITHUB_OUTPUT -Append -Encoding UTF8
    }
}

$info.PSObject.Properties | ForEach-Object { Write-GithubOutput $_.Name $_.Value }
Write-GithubOutput 'short_version' $shortVersion
Write-GithubOutput 'targets' (@{ include = $matrix } | ConvertTo-Json -Depth 10 -Compress)
