param([string]$JavaHome='F:/Codex/.tools/jdk25/jdk-25.0.4.1+1')
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    $info=Get-Content build.info.json -Raw | ConvertFrom-Json
    $cp=(Get-Content work/verification-classpath.txt -Raw).Trim()
    $classes=Join-Path $root 'work/sync/verifier-classes'
    $report=Join-Path $root 'work/sync/asm'
    New-Item -ItemType Directory -Force $classes,$report | Out-Null
    & "$JavaHome/bin/javac.exe" --release 21 -encoding UTF-8 -cp $cp -d $classes verification/src/main/java/cloudskinloader/verification/FabricCompatibilityVerifier.java
    if($LASTEXITCODE -ne 0){throw 'Verifier compilation failed'}
    $rows=@()
    foreach($v in $info.game_versions){
        $mod=(Resolve-Path "Bootstrap/build/libs/CloudSkinLoader_Fabric-$($info.release_version)-mc$v.jar").Path
        $before=(Get-FileHash -LiteralPath $mod -Algorithm SHA256).Hash.ToLowerInvariant()
        $client=(Resolve-Path "work/clients/$v.jar").Path
        $output=Join-Path $report "compatibility-$v.json"
        & "$JavaHome/bin/java.exe" -cp "$classes;$mod;$cp;$client" cloudskinloader.verification.FabricCompatibilityVerifier $v $client $mod $output intermediary
        $code=$LASTEXITCODE
        $after=(Get-FileHash -LiteralPath $mod -Algorithm SHA256).Hash.ToLowerInvariant()
        if($before -cne $after){throw 'Artifact mutated during ASM checks'}
        $value=Get-Content $output -Raw | ConvertFrom-Json
        $rows+=[pscustomobject]@{minecraft=$v;artifact=$mod;sha256=$after;clientSha256=(Get-FileHash -LiteralPath $client -Algorithm SHA256).Hash.ToLowerInvariant();exitCode=$code;total=$value.total;failures=$value.failures;errors=$value.errors;skipped=$value.skipped;transformedTargets=$value.transformedTargets;analyzedMethods=$value.analyzedMethods}
    }
    $summary=[pscustomobject]@{release=$info.release_version;mapping='intermediary';total=($rows.total|Measure-Object -Sum).Sum;failures=($rows.failures|Measure-Object -Sum).Sum;errors=($rows.errors|Measure-Object -Sum).Sum;skipped=($rows.skipped|Measure-Object -Sum).Sum;versions=$rows}
    $summary|ConvertTo-Json -Depth 7|Set-Content (Join-Path $report 'summary.json') -Encoding utf8
    if(@($rows|Where-Object {$_.exitCode -ne 0}).Count -or $summary.failures -or $summary.errors){throw 'ASM verification failed'}
    Write-Output "FABRIC_SYNC_ASM_OK targets=5 total=$($summary.total) failures=0 errors=0 skipped=0"
} finally {Pop-Location}
