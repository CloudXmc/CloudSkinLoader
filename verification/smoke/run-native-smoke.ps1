param(
    [string]$ProjectRoot = (Split-Path -Parent (Split-Path -Parent $PSScriptRoot)),
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$ReportDirectory = ''
)
if (!$JavaHome) { throw 'Supply a Java 25 JDK through -JavaHome or JAVA_HOME.' }
$ErrorActionPreference='Stop'
$project=$ProjectRoot
Set-Location $project
$root=if ($ReportDirectory) { $ReportDirectory } else { Join-Path $project 'work\r3-verification\native-smoke' }
$classes=Join-Path $root 'classes'
$libraries=Join-Path $root 'libraries'
New-Item -ItemType Directory -Force -Path $classes,$libraries | Out-Null
$java=Join-Path $JavaHome 'bin/java.exe'
$javac=Join-Path $JavaHome 'bin/javac.exe'
$loadercp=(Get-Content -LiteralPath 'work\smoke\classpath-0.20.1.txt' -Raw).Trim()
& $javac --release 21 -encoding UTF-8 -cp $loadercp -d $classes (Join-Path $PSScriptRoot 'NativeImageSnapshotSmoke.java')
if($LASTEXITCODE -ne 0){throw 'Harness compilation failed'}
$info=Get-Content -LiteralPath (Join-Path $project 'build.info.json') -Raw | ConvertFrom-Json
$release=[string]$info.release_version
if(!$release){$release=[string]$info.mod_version}
$mod=(Resolve-Path ("Bootstrap/build/libs/$($info.mod_name)_$($info.edition)-$release.jar")).Path
$downloads=@()
$results=@()
foreach($version in @('26.1','26.1.1','26.1.2','26.2','26.3')){
    $meta=Get-Content -LiteralPath "work\metadata\$version.json" -Raw | ConvertFrom-Json
    $extra=@()
    $selected=@($meta.libraries | Where-Object {
        $_.name -match '^org.lwjgl:(lwjgl|lwjgl-stb|lwjgl-freetype):[^:]+$' -or
        $_.name -match '^org.lwjgl:(lwjgl|lwjgl-stb):[^:]+:(natives-windows|unsafe)$' -or
        $_.name -match '^com.mojang:jtracy:[^:]+(:natives-windows)?$'
    })
    foreach($library in $selected){
        $artifact=$library.downloads.artifact
        $name=($library.name -replace ':','_')+'.jar'
        $destination=Join-Path $libraries $name
        $existing=@((Join-Path $project "work\smoke\libraries\$name")) | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
        if($existing){$destination=$existing}
        elseif(!(Test-Path -LiteralPath $destination)){
            Invoke-WebRequest -Uri $artifact.url -OutFile $destination -TimeoutSec 25
        }
        $sha1=(Get-FileHash -LiteralPath $destination -Algorithm SHA1).Hash.ToLowerInvariant()
        if($sha1 -ne $artifact.sha1){throw "Official SHA1 mismatch: $($library.name)"}
        $extra+=$destination
        $downloads+=[pscustomobject]@{minecraft=$version;name=$library.name;url=$artifact.url;sha1=$sha1;verified=$true}
    }
    $gamecp=(Get-Content -LiteralPath "work\smoke\classpath-$version.txt" -Raw).Trim()
    $client=(Resolve-Path "work\clients\$version.jar").Path
    if((Get-FileHash -LiteralPath $client -Algorithm SHA1).Hash.ToLowerInvariant() -ne $meta.downloads.client.sha1){throw "Official client SHA1 mismatch: $version"}
    $run=Join-Path $root "game-$version"
    New-Item -ItemType Directory -Force -Path $run | Out-Null
    $modHash=(Get-FileHash -LiteralPath $mod -Algorithm SHA256).Hash.ToLowerInvariant()
    Push-Location -LiteralPath $run
    try {
        & $java '-Xverify:all' '--enable-native-access=ALL-UNNAMED' '-Djava.awt.headless=true' '-Dfabric.noGui=true' "-Dfabric.addMods=$mod" "-Dfabric.gameJarPath=$client" '-cp' "$classes;$loadercp;$gamecp;$($extra -join ';');$client" NativeImageSnapshotSmoke $version $run > (Join-Path $root "native-$version.log") 2>&1
        $code=$LASTEXITCODE
    } finally { Pop-Location }
    $line=Select-String -LiteralPath (Join-Path $root "native-$version.log") -Pattern '^NATIVE_IMAGE_SMOKE_OK' | Select-Object -ExpandProperty Line
    $results+=[pscustomobject]@{minecraft=$version;loader='0.20.1';exitCode=$code;success=[bool]$line;jarSha256=$modHash;result=$line}
    Write-Output "$version exit=$code $line"
}
$downloads | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $root 'official-dependencies.json') -Encoding utf8
$results | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $root 'native-smoke-results.json') -Encoding utf8
if(@($results | Where-Object { !$_.success -or $_.exitCode -ne 0 }).Count -gt 0){throw 'Native CPU smoke failed; inspect per-version logs'}
