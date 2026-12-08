param(
    [string]$ProjectRoot = (Split-Path -Parent $PSScriptRoot),
    [string]$Report = 'work/r3-verification/final/artifact-inspection.json'
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression
$info = Get-Content -LiteralPath (Join-Path $ProjectRoot 'build.info.json') -Raw | ConvertFrom-Json
$expectedIcon = (Get-FileHash -LiteralPath (Join-Path $ProjectRoot 'Bootstrap/FabricV1/src/main/resources/icon.png') -Algorithm SHA256).Hash.ToLowerInvariant()
$license = (Get-FileHash -LiteralPath (Join-Path $ProjectRoot 'LICENSE') -Algorithm SHA256).Hash.ToLowerInvariant()
$notice = (Get-FileHash -LiteralPath (Join-Path $ProjectRoot 'Bootstrap/Core/src/main/resources/NOTICE.upstream.txt') -Algorithm SHA256).Hash.ToLowerInvariant()
$script:checks = 0
function Assert-Release([bool]$Condition, [string]$Message) {
    $script:checks++
    if (!$Condition) { throw $Message }
}
function Hash-Bytes([byte[]]$Bytes) {
    $sha = [Security.Cryptography.SHA256]::Create()
    try { return ([BitConverter]::ToString($sha.ComputeHash($Bytes))).Replace('-','').ToLowerInvariant() }
    finally { $sha.Dispose() }
}
function Read-Entry($Archive, [string]$Name) {
    $entry = $Archive.GetEntry($Name)
    if (!$entry) { throw "Missing JAR entry: $Name" }
    $stream = $entry.Open(); $memory = [IO.MemoryStream]::new()
    try { $stream.CopyTo($memory); return ,$memory.ToArray() }
    finally { $stream.Dispose(); $memory.Dispose() }
}
function Inspect-Classes($Archive) {
    $names = @($Archive.Entries | ForEach-Object FullName)
    Assert-Release (@($names | Group-Object | Where-Object Count -GT 1).Count -eq 0) 'Duplicate JAR entries'
    Assert-Release (@($names | Where-Object { $_ -match '(^|/)(net/minecraft|com/mojang|com/google|org/lwjgl|org/objectweb|org/junit|net/fabricmc)/.*\.class$' }).Count -eq 0) 'Dependency or compile stub packaged'
    Assert-Release (@($names | Where-Object { $_ -match '(^|/)(test|verification)/|R3.*Test\.class|(^|/)(forge|neoforge)/|mcmod\.info$|META-INF/(neoforge\.)?mods\.toml$|plugin\.yml$' }).Count -eq 0) 'Tests or other loader entries packaged'
    $classes = @($Archive.Entries | Where-Object FullName -Like '*.class')
    $majors = @{}
    foreach ($entry in $classes) {
        [byte[]]$bytes = Read-Entry $Archive $entry.FullName
        Assert-Release ($bytes.Length -gt 8 -and $bytes[0] -eq 202 -and $bytes[1] -eq 254 -and $bytes[2] -eq 186 -and $bytes[3] -eq 190) "Invalid class: $($entry.FullName)"
        $major = ([int]$bytes[6] * 256) + [int]$bytes[7]
        Assert-Release ($major -le 65) "Class requires newer than compilation target Java21: $($entry.FullName) $major"
        $majors[[string]$major] = 1 + [int]$majors[[string]$major]
    }
    return [pscustomobject]@{ entries=$names.Count;classes=$classes.Count;classMajors=$majors }
}
$jars = @(Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'Bootstrap/build/libs') -Filter '*.jar' -File | Sort-Object Name)
Assert-Release ($jars.Count -eq 6) 'Expected five exact JARs and one universal JAR'
$results = @(); $payloadHash = $null; $binaryEntries = $null
foreach ($file in $jars) {
    $archive = [IO.Compression.ZipFile]::OpenRead($file.FullName)
    try {
        $meta = [Text.Encoding]::UTF8.GetString((Read-Entry $archive 'fabric.mod.json')) | ConvertFrom-Json
        $mixins = [Text.Encoding]::UTF8.GetString((Read-Entry $archive 'cloudskinloader.bootstrap.fabric.v1.mixins.json')) | ConvertFrom-Json
        Assert-Release ($meta.version -eq $info.release_version -and $meta.id -eq 'cloudskinloader-bootstrap') 'Wrong mod id or r3 release version'
        Assert-Release ($meta.environment -eq 'client' -and $meta.depends.java -eq '>=25' -and $meta.depends.fabricloader -eq '>=0.19.5') 'Wrong runtime dependency metadata'
        $game = if ($file.Name -match '-mc(.+)\.jar$') { $Matches[1] } else { $null }
        $expectedGames = if ($game) { @($game) } else { @($info.game_versions) }
        Assert-Release ((@($meta.depends.minecraft) -join ',') -ceq ($expectedGames -join ',')) "Incorrect Minecraft constraints: $($file.Name)"
        Assert-Release ($meta.icon -eq 'icon.png' -and $meta.license -eq 'GPL-3.0-only') 'Icon path/license metadata changed'
        Assert-Release ($mixins.package -eq 'cloudskinloader.bootstrap.fabric.v1.mixin') 'Invalid mixin metadata'
        Assert-Release ((Hash-Bytes (Read-Entry $archive 'LICENSE')) -eq $license) 'Outer GPL license differs from r3 input'
        Assert-Release ((Hash-Bytes (Read-Entry $archive 'NOTICE.upstream.txt')) -eq $notice) 'Original historical notice was lost'
        [byte[]]$icon = Read-Entry $archive 'icon.png'
        Assert-Release ((Hash-Bytes $icon) -eq $expectedIcon) 'User icon bytes differ'
        $width = ([int]$icon[16]*16777216)+([int]$icon[17]*65536)+([int]$icon[18]*256)+[int]$icon[19]
        $height = ([int]$icon[20]*16777216)+([int]$icon[21]*65536)+([int]$icon[22]*256)+[int]$icon[23]
        Assert-Release ($width -eq 512 -and $height -eq 512) 'Unexpected PNG dimensions'
        $brand = [Text.Encoding]::ASCII.GetString((Read-Entry $archive 'cloudskinloader/bootstrap/fabric/v1/mixin/ClientBrandMixin.class'))
        Assert-Release ($brand.Contains('|cloudskinloader:15.1.41-r3|') -and !$brand.Contains('|cloudskinloader:15.1.41|') -and !$brand.Contains("|cloudskinloader:$($info.release_version)|")) 'Incorrect brand protocol'
        $outer = Inspect-Classes $archive
        $currentEntries = @($archive.Entries | Where-Object { $_.Name -and $_.FullName -notin @('fabric.mod.json','META-INF/MANIFEST.MF') } | Sort-Object FullName | ForEach-Object { $_.FullName + ' ' + (Hash-Bytes (Read-Entry $archive $_.FullName)) })
        if ($binaryEntries) { Assert-Release (($currentEntries -join "`n") -ceq ($binaryEntries -join "`n")) 'Shared production entries differ between exact/universal JARs' }
        else { $binaryEntries = $currentEntries }
        [byte[]]$payload = Read-Entry $archive 'META-INF/jar-jar/CloudSkinLoader-Common.jar'
        $currentHash = Hash-Bytes $payload
        if ($payloadHash) { Assert-Release ($currentHash -eq $payloadHash) 'Common runtime differs between JARs' } else { $payloadHash = $currentHash }
        $memory = [IO.MemoryStream]::new($payload, $false)
        $common = [IO.Compression.ZipArchive]::new($memory, [IO.Compression.ZipArchiveMode]::Read)
        try {
            Assert-Release ((Hash-Bytes (Read-Entry $common 'LICENSE')) -eq $license) 'Nested GPL license differs from r3 input'
            $manifest = [Text.Encoding]::UTF8.GetString((Read-Entry $common 'META-INF/MANIFEST.MF'))
            Assert-Release ($manifest.Contains('Multi-Release: true')) 'Multi-Release flag missing'
            Assert-Release ([bool]$common.GetEntry('META-INF/versions/21/cloudskinloader/utils/ThreadPoolFactory.class')) 'Java21 runtime provider missing'
            Assert-Release (@($common.Entries | Where-Object FullName -Like '*.jar').Count -eq 0) 'Unexpected third party nested dependency'
            $inner = Inspect-Classes $common
        } finally { $common.Dispose(); $memory.Dispose() }
        $results += [pscustomobject]@{file=$file.Name;bytes=$file.Length;sha256=(Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant();games=$expectedGames;iconSha256=$expectedIcon;iconWidth=$width;iconHeight=$height;brand='|cloudskinloader:15.1.41-r3|';outer=$outer;common=$inner;commonSha256=$currentHash;passed=$true}
    } finally { $archive.Dispose() }
}
$suites = @()
foreach ($directory in @('Common/build/test-results/test','Bootstrap/Core/build/test-results/test')) {
    foreach ($file in Get-ChildItem -LiteralPath (Join-Path $ProjectRoot $directory) -Filter '*.xml' -File) {
        [xml]$xml = Get-Content -LiteralPath $file.FullName -Raw
        $suite = $xml.testsuite
        $suites += [pscustomobject]@{name=[string]$suite.name;tests=[int]$suite.tests;failures=[int]$suite.failures;errors=[int]$suite.errors;skipped=[int]$suite.skipped}
    }
}
$tests = [pscustomobject]@{tests=($suites.tests|Measure-Object -Sum).Sum;failures=($suites.failures|Measure-Object -Sum).Sum;errors=($suites.errors|Measure-Object -Sum).Sum;skipped=($suites.skipped|Measure-Object -Sum).Sum;suites=$suites}
Assert-Release ($tests.tests -gt 0 -and $tests.failures -eq 0 -and $tests.errors -eq 0 -and $tests.skipped -eq 0) 'Full-build JUnit evidence missing or failed'
$output = [pscustomobject]@{release=$info.release_version;inspectionChecks=$script:checks;failures=0;errors=0;skipped=0;unitTests=$tests;jars=$results}
$target = Join-Path $ProjectRoot $Report
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $target) | Out-Null
$output | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $target -Encoding utf8
Write-Output "RELEASE_INSPECTION_OK checks=$($script:checks) artifacts=$($results.Count) JUnit=$($tests.tests) failures=0 errors=0 skipped=0"
