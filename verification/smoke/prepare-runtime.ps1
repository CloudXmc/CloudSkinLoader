param(
    [string]$ProjectRoot = (Split-Path -Parent (Split-Path -Parent $PSScriptRoot)),
    [string]$Proxy = ''
)
$ErrorActionPreference = 'Stop'
$root = $ProjectRoot
$versions = @('26.1','26.1.1','26.1.2','26.2','26.3')
$wanted = '^(com\.google\.(code\.gson|guava):|com\.mojang:(authlib|datafixerupper|logging):|commons-codec:|commons-io:|org\.apache\.commons:commons-lang3:|org\.apache\.logging\.log4j:|org\.slf4j:|it\.unimi\.dsi:fastutil:|org\.joml:|net\.sf\.jopt-simple:|org\.lwjgl:lwjgl:)'
$artifacts = @{}
$profiles = @{}
New-Item -ItemType Directory -Force -Path "$root\work\smoke\libraries" | Out-Null
New-Item -ItemType Directory -Force -Path "$root\work\metadata","$root\work\clients" | Out-Null
$webOptions = @{ TimeoutSec=60 }
if ($Proxy) { $webOptions.Proxy = $Proxy }
$manifest = Invoke-RestMethod 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json' @webOptions
foreach ($ver in $versions) {
    $versionEntry = $manifest.versions | Where-Object id -EQ $ver | Select-Object -First 1
    if (!$versionEntry) { throw "Official version not found: $ver" }
    $meta = Invoke-RestMethod $versionEntry.url @webOptions
    $meta | ConvertTo-Json -Depth 30 | Set-Content -LiteralPath "$root\work\metadata\$ver.json" -Encoding utf8
    $client = "$root\work\clients\$ver.jar"
    if (!(Test-Path -LiteralPath $client) -or (Get-FileHash -LiteralPath $client -Algorithm SHA1).Hash.ToLowerInvariant() -ne $meta.downloads.client.sha1) {
        $curlArgs = @('--fail','--silent','--show-error','--retry','1','--max-time','180','--output',$client,$meta.downloads.client.url)
        if ($Proxy) { $curlArgs = @('--proxy',$Proxy) + $curlArgs }
        & curl.exe @curlArgs
        if ($LASTEXITCODE -ne 0 -or (Get-FileHash -LiteralPath $client -Algorithm SHA1).Hash.ToLowerInvariant() -ne $meta.downloads.client.sha1) { throw "Client download or SHA1 verification failed: $ver" }
    }
    $meta = Get-Content -LiteralPath "$root\work\metadata\$ver.json" -Raw | ConvertFrom-Json
    $profiles[$ver] = @($meta.libraries | Where-Object { $_.name -match $wanted -and $_.name.Split(':').Count -eq 3 })
    foreach ($lib in $profiles[$ver]) {
        $c = $lib.name.Split(':')
        $file = "$($c[1])-$($c[2]).jar"
        $cached = Get-ChildItem -LiteralPath "$env:USERPROFILE\.gradle\caches\modules-2\files-2.1\$($c[0])\$($c[1])\$($c[2])" -Filter $file -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
        $path = if ($cached) { $cached.FullName } else { "$root\work\smoke\libraries\$($lib.name.Replace(':','_')).jar" }
        $artifacts[$lib.name] = @{ path=$path; url=$lib.downloads.artifact.url; sha1=$lib.downloads.artifact.sha1 }
    }
}
foreach ($loader in @('0.19.5','0.20.1')) {
    $profile = Invoke-RestMethod "https://meta.fabricmc.net/v2/versions/loader/26.3/$loader/profile/json" @webOptions
    $profile | ConvertTo-Json -Depth 30 | Set-Content -LiteralPath "$root\work\metadata\fabric-loader-$loader.json" -Encoding utf8
    $profiles[$loader] = @($profile.libraries)
    foreach ($lib in $profile.libraries) {
        $c = $lib.name.Split(':')
        $file = "$($c[1])-$($c[2]).jar"
        $cached = Get-ChildItem -LiteralPath "$env:USERPROFILE\.gradle\caches\modules-2\files-2.1\$($c[0])\$($c[1])\$($c[2])" -Filter $file -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
        $path = if ($cached) { $cached.FullName } else { "$root\work\smoke\libraries\$($lib.name.Replace(':','_')).jar" }
        $url = "$($lib.url)$($c[0].Replace('.','/'))/$($c[1])/$($c[2])/$file"
        $artifacts[$lib.name] = @{ path=$path; url=$url; sha1=$null }
    }
}
function Wait-RuntimeDownloads {
    param([object[]]$Downloads)
    $failures = @()
    foreach ($download in $Downloads) {
        $download.Process.WaitForExit()
        $exitCode = $download.Process.ExitCode
        $download.Process.Dispose()
        if ($exitCode -ne 0) { $failures += "$($download.Name) (curl exit $exitCode)" }
    }
    if ($failures.Count) { throw "Library downloads failed: $($failures -join ', ')" }
}
$pending = @()
foreach ($item in $artifacts.GetEnumerator()) {
    $entry = $item.Value
    if (Test-Path -LiteralPath $entry.path) { continue }
    if ($pending.Count -ge 6) { Wait-RuntimeDownloads -Downloads $pending; $pending = @() }
    $curlArgs = @('--fail','--silent','--show-error','--retry','1','--max-time','180','--output',$entry.path,$entry.url)
    if ($Proxy) { $curlArgs = @('--proxy',$Proxy) + $curlArgs }
    $startInfo = [System.Diagnostics.ProcessStartInfo]::new()
    $startInfo.FileName = 'curl.exe'
    $startInfo.UseShellExecute = $false
    $startInfo.CreateNoWindow = $true
    foreach ($argument in $curlArgs) { $startInfo.ArgumentList.Add([string]$argument) }
    $pending += [PSCustomObject]@{ Name=$item.Key; Process=[System.Diagnostics.Process]::Start($startInfo) }
}
if ($pending.Count) { Wait-RuntimeDownloads -Downloads $pending }
foreach ($item in $artifacts.GetEnumerator()) {
    $entry = $item.Value
    if (!(Test-Path -LiteralPath $entry.path) -or (Get-Item -LiteralPath $entry.path).Length -eq 0) { throw "Missing library $($item.Key)" }
    if ($entry.sha1) {
        $hash = (Get-FileHash -LiteralPath $entry.path -Algorithm SHA1).Hash.ToLowerInvariant()
        if ($hash -ne $entry.sha1) { throw "SHA1 mismatch $($item.Key)" }
    }
}
foreach ($key in $profiles.Keys) {
    $paths = foreach ($lib in $profiles[$key]) { $artifacts[$lib.name].path }
    $paths -join ';' | Set-Content -LiteralPath "$root\work\smoke\classpath-$key.txt" -Encoding utf8
}
"Prepared $($artifacts.Count) exact-version libraries; official game library SHA1 values verified."
