param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$ProjectRoot = (Split-Path -Parent (Split-Path -Parent $PSScriptRoot)),
    [string]$ReportDirectory = '',
    [switch]$IncludeExactArtifacts,
    [switch]$CheckWrongVersions
)
$ErrorActionPreference = 'Stop'
if (!$JavaHome) { throw 'Supply a Java 25 JDK through -JavaHome or JAVA_HOME.' }
$info = Get-Content -LiteralPath (Join-Path $ProjectRoot 'build.info.json') -Raw | ConvertFrom-Json
$version = [string]$info.release_version
if (!$version) { $version = [string]$info.mod_version }
$baseName = "$($info.mod_name)_$($info.edition)-$version"
if (!$ReportDirectory) { $ReportDirectory = Join-Path $ProjectRoot 'work/r3-verification/deep' }
New-Item -ItemType Directory -Force -Path $ReportDirectory | Out-Null
$classes = Join-Path $ReportDirectory 'classes'
$libraries = Join-Path $ReportDirectory 'libraries'
New-Item -ItemType Directory -Force -Path $classes,$libraries | Out-Null
$java = Join-Path $JavaHome 'bin/java.exe'
$javac = Join-Path $JavaHome 'bin/javac.exe'
$loaderClasspath = (Get-Content -LiteralPath (Join-Path $ProjectRoot 'work/smoke/classpath-0.19.5.txt') -Raw).Trim()
& $javac --release 21 -cp $loaderClasspath -d $classes (Join-Path $PSScriptRoot 'DeepLinkSmoke.java')
if ($LASTEXITCODE -ne 0) { throw 'Deep smoke harness compilation failed.' }
$cacheRoot = Join-Path $env:USERPROFILE '.gradle/caches/modules-2/files-2.1'
$gameClasspaths = @{}
foreach ($game in $info.game_versions) {
    $meta = Get-Content -LiteralPath (Join-Path $ProjectRoot "work/metadata/$game.json") -Raw | ConvertFrom-Json
    $client = Join-Path $ProjectRoot "work/clients/$game.jar"
    if ((Get-FileHash -LiteralPath $client -Algorithm SHA1).Hash.ToLowerInvariant() -ne $meta.downloads.client.sha1) { throw "Official client hash mismatch: $game" }
    $extra = @()
    foreach ($library in ($meta.libraries | Where-Object {
        (($_.name -split ':').Count -eq 3 -and $_.name -match '^com.mojang:(brigadier|jtracy):|^io.netty:|^org.lwjgl:lwjgl-freetype:') -or $_.name -match '^org.lwjgl:lwjgl:.*:unsafe$'
    })) {
        $artifact = $library.downloads.artifact
        $destination = Join-Path $libraries (($library.name -replace ':','_') + '.jar')
        $cached = Get-ChildItem -LiteralPath (Join-Path $cacheRoot (($library.name -split ':') -join '/')) -File -Filter ([IO.Path]::GetFileName($artifact.path)) -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($cached) { $destination = $cached.FullName }
        elseif (!(Test-Path -LiteralPath $destination)) {
            $dependencyCache = Join-Path $ProjectRoot ('work/smoke/libraries/' + (($library.name -replace ':','_') + '.jar'))
            if (Test-Path -LiteralPath $dependencyCache) { Copy-Item -LiteralPath $dependencyCache -Destination $destination }
            else { Invoke-WebRequest -Uri $artifact.url -OutFile $destination -TimeoutSec 60 }
        }
        if ((Get-FileHash -LiteralPath $destination -Algorithm SHA1).Hash.ToLowerInvariant() -ne $artifact.sha1) { throw "Official dependency hash mismatch: $($library.name)" }
        $extra += $destination
    }
    $gameClasspaths[$game] = (Get-Content -LiteralPath (Join-Path $ProjectRoot "work/smoke/classpath-$game.txt") -Raw).Trim() + ';' + ($extra -join ';') + ';' + $client
}
$results = [Collections.Generic.List[object]]::new()
function Run-Combination([string]$Game,[string]$Loader,[string]$ModVersion,[bool]$ExpectedAccept) {
    $suffix = if ($ModVersion -eq 'universal') { '' } else { "-mc$ModVersion" }
    $mod = Join-Path $ProjectRoot "Bootstrap/build/libs/$baseName$suffix.jar"
    $fabric = (Get-Content -LiteralPath (Join-Path $ProjectRoot "work/smoke/classpath-$Loader.txt") -Raw).Trim()
    $classpath = "$classes;$fabric;$($gameClasspaths[$Game])"
    $runDirectory = Join-Path $ReportDirectory "run-$Game-$Loader-$ModVersion"
    New-Item -ItemType Directory -Force -Path $runDirectory | Out-Null
    $log = Join-Path $ReportDirectory "deep-$Game-$Loader-$ModVersion.log"
    Push-Location -LiteralPath $runDirectory
    try {
        & $java '-Xverify:all' '-Djava.awt.headless=true' '-Dfabric.noGui=true' "-Dfabric.addMods=$mod" "-Dfabric.gameJarPath=$ProjectRoot/work/clients/$Game.jar" '-cp' $classpath DeepLinkSmoke $Game $Loader $runDirectory > $log 2>&1
        $code = $LASTEXITCODE
    } finally { Pop-Location }
    $loaded = $code -eq 0 -and (Select-String -LiteralPath $log -Pattern '^DEEP_LINK_SMOKE_OK ' -Quiet)
    $rejected = $code -ne 0 -and (Select-String -LiteralPath $log -Pattern 'HARD_DEP_INCOMPATIBLE_PRESELECTED' -Quiet)
    $passed = if ($ExpectedAccept) { $loaded } else { $rejected }
    $results.Add([pscustomobject]@{game=$Game;loader=$Loader;mod=$ModVersion;expectedAccept=$ExpectedAccept;loaded=[bool]$loaded;rejected=[bool]$rejected;passed=[bool]$passed;exitCode=$code;sha256=(Get-FileHash -LiteralPath $mod -Algorithm SHA256).Hash.ToLowerInvariant();log=$log})
    Write-Host "$Game / $Loader / $ModVersion : expectedAccept=$ExpectedAccept passed=$passed"
}
foreach ($game in $info.game_versions) {
    foreach ($loader in @('0.19.5','0.20.1')) {
        Run-Combination $game $loader $game $true
    }
}
if ($CheckWrongVersions) {
    Run-Combination '26.3' '0.20.1' '26.1' $false
    Run-Combination '26.1' '0.19.5' '26.3' $false
    Run-Combination '26.1.1' '0.20.1' '26.1' $false
    Run-Combination '26.1' '0.20.1' '26.1.1' $false
}
$results | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $ReportDirectory 'deep-matrix-results.json') -Encoding utf8
if (@($results | Where-Object { !$_.passed }).Count) { throw 'Deep compatibility matrix failed. Inspect the corresponding logs.' }
Write-Host "DEEP_MATRIX_OK combinations=$($results.Count)"
exit 0
