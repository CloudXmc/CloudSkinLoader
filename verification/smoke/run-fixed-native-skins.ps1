param(
    [string]$ProjectRoot=(Split-Path -Parent (Split-Path -Parent $PSScriptRoot)),
    [string]$JavaHome='F:/Codex/.tools/jdk25/jdk-25.0.4.1+1',
    [string[]]$Versions=@('26.1','26.1.1','26.1.2','26.2','26.3')
)
$ErrorActionPreference='Stop'
Push-Location $ProjectRoot
try {
    $root=Join-Path $ProjectRoot 'work/r3-fix-all/native-skins'
    $classes=Join-Path $root 'classes'
    New-Item -ItemType Directory -Force $classes | Out-Null
    $loadercp=(Get-Content 'work/smoke/classpath-0.20.1.txt' -Raw).Trim()
    & "$JavaHome/bin/javac.exe" --release 21 -encoding UTF-8 -cp $loadercp -d $classes (Join-Path $PSScriptRoot 'FixedNativeSkinSmoke.java')
    if($LASTEXITCODE -ne 0){throw 'Native fix harness compile failed'}
    $info=Get-Content 'build.info.json' -Raw | ConvertFrom-Json
    $results=@()
    foreach($version in $Versions){
        $mod=(Resolve-Path "Bootstrap/build/libs/$($info.mod_name)_$($info.edition)-$($info.release_version)-mc$version.jar").Path
        $meta=Get-Content "work/metadata/$version.json" -Raw | ConvertFrom-Json
        $client=(Resolve-Path "work/clients/$version.jar").Path
        if((Get-FileHash $client -Algorithm SHA1).Hash.ToLowerInvariant() -ne $meta.downloads.client.sha1){throw "Client checksum mismatch: $version"}
        $extra=@()
        foreach($library in @($meta.libraries | Where-Object {
            $_.name -match '^org.lwjgl:(lwjgl|lwjgl-stb|lwjgl-freetype):[^:]+$' -or
            $_.name -match '^org.lwjgl:(lwjgl|lwjgl-stb):[^:]+:(natives-windows|unsafe)$' -or
            $_.name -match '^com.mojang:jtracy:[^:]+(:natives-windows)?$'
        })){
            $name=($library.name -replace ':','_')+'.jar'
            $file=@("$ProjectRoot/work/smoke/libraries/$name","$ProjectRoot/work/r3-verification/native-smoke/libraries/$name") | Where-Object {Test-Path -LiteralPath $_} | Select-Object -First 1
            if(!$file -or (Get-FileHash $file -Algorithm SHA1).Hash.ToLowerInvariant() -ne $library.downloads.artifact.sha1){throw "Missing/mismatched cached native dependency: $name"}
            $extra+=$file
        }
        # 最小客户端实例的类链接还需要实际游戏使用的 Brigadier/Netty；逐元数据核验缓存。
        foreach($library in @($meta.libraries | Where-Object { ($_.name -split ':').Count -eq 3 -and $_.name -match '^com.mojang:brigadier:|^io.netty:' })){
            $name=($library.name -replace ':','_')+'.jar'
            $cache=Join-Path $env:USERPROFILE ('.gradle/caches/modules-2/files-2.1/'+(($library.name -split ':') -join '/'))
            $file=@("$ProjectRoot/work/smoke/libraries/$name","$ProjectRoot/work/r3-verification/deep/libraries/$name") | Where-Object {Test-Path -LiteralPath $_} | Select-Object -First 1
            if(!$file){$file=(Get-ChildItem -LiteralPath $cache -Recurse -File -Filter '*.jar' -ErrorAction SilentlyContinue | Select-Object -First 1).FullName}
            if(!$file -or (Get-FileHash $file -Algorithm SHA1).Hash.ToLowerInvariant() -ne $library.downloads.artifact.sha1){throw "Missing/mismatched linked dependency: $name"}
            $extra+=$file
        }
        $gamecp=(Get-Content "work/smoke/classpath-$version.txt" -Raw).Trim()
        $run=Join-Path $root "game-$version"; New-Item -ItemType Directory -Force $run | Out-Null
        $log=Join-Path $root "native-fix-$version.log"
        Push-Location -LiteralPath $run
        try {
            & "$JavaHome/bin/java.exe" '-Xverify:all' '--enable-native-access=ALL-UNNAMED' '-Djava.awt.headless=true' '-Dfabric.noGui=true' "-Dfabric.addMods=$mod" "-Dfabric.gameJarPath=$client" -cp "$classes;$loadercp;$gamecp;$($extra -join ';');$client" FixedNativeSkinSmoke $version $run > $log 2>&1
            $code=$LASTEXITCODE
        } finally { Pop-Location }
        $line=Select-String -LiteralPath $log -Pattern '^FIXED_NATIVE_SKIN_OK ' | Select-Object -ExpandProperty Line
        $results+=[pscustomobject]@{minecraft=$version;loader='0.20.1';exitCode=$code;passed=[bool]$line;jarSha256=(Get-FileHash $mod -Algorithm SHA256).Hash.ToLowerInvariant();result=$line}
        Write-Output "$version exit=$code $line"
    }
    $results | ConvertTo-Json -Depth 5 | Set-Content -Encoding utf8 (Join-Path $root 'fixed-native-results.json')
    if(@($results | Where-Object {$_.exitCode -ne 0 -or !$_.passed}).Count){throw 'Native skin fix validation failed'}
} finally { Pop-Location }
