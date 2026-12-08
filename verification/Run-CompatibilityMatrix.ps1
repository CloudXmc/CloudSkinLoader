param(
    [Parameter(Mandatory = $true)][string]$JavaHome,
    [Parameter(Mandatory = $true)][string]$ClasspathFile,
    [Parameter(Mandatory = $true)][string]$Artifact,
    [string]$ClientDirectory = 'work/clients',
    [string]$ReportDirectory = 'verification/reports',
    [string[]]$Versions = @('26.1', '26.1.1', '26.1.2', '26.2', '26.3')
)
$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
Push-Location $project
try {
    $artifactPath = (Resolve-Path -LiteralPath $Artifact).Path
    $dependencyClasspath = (Get-Content -LiteralPath $ClasspathFile -Raw -Encoding UTF8).Trim()
    $classpath = "$artifactPath;$dependencyClasspath"
    $classes = Join-Path $PSScriptRoot 'build/classes'
    New-Item -ItemType Directory -Force -Path $classes, $ReportDirectory | Out-Null
    $source = Join-Path $PSScriptRoot 'src/main/java/cloudskinloader/verification/FabricCompatibilityVerifier.java'
    & (Join-Path $JavaHome 'bin/javac.exe') --release 21 -encoding UTF-8 -cp $classpath -d $classes $source
    if ($LASTEXITCODE -ne 0) { throw 'Verification source compilation failed.' }
    $failedVersions = [System.Collections.Generic.List[string]]::new()
    foreach ($version in $Versions) {
        $client = (Resolve-Path -LiteralPath (Join-Path $ClientDirectory "$version.jar")).Path
        $report = Join-Path $ReportDirectory "compatibility-$version.json"
        Write-Host "Verifying official Minecraft $version bytecode..."
        # 每个版本独立 JVM，避免静态版本缓存误用另一个游戏版本。
        & (Join-Path $JavaHome 'bin/java.exe') -cp "$classes;$classpath;$client" cloudskinloader.verification.FabricCompatibilityVerifier $version $client $artifactPath $report
        if ($LASTEXITCODE -ne 0) { $failedVersions.Add($version) }
    }
    $reports = @($Versions | ForEach-Object { Get-Content -LiteralPath (Join-Path $ReportDirectory "compatibility-$_.json") -Raw -Encoding UTF8 | ConvertFrom-Json })
    $summary = [pscustomobject]@{
        total = ($reports | Measure-Object -Property total -Sum).Sum
        failures = ($reports | Measure-Object -Property failures -Sum).Sum
        errors = ($reports | Measure-Object -Property errors -Sum).Sum
        skipped = ($reports | Measure-Object -Property skipped -Sum).Sum
        transformedTargets = ($reports | Measure-Object -Property transformedTargets -Sum).Sum
        analyzedMethods = ($reports | Measure-Object -Property analyzedMethods -Sum).Sum
        versions = @($reports | Select-Object minecraft, total, failures, errors, skipped, transformedTargets, analyzedMethods, selectedRules, appliedRules)
    }
    $summary | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $ReportDirectory 'compatibility-summary.json') -Encoding UTF8
    $summary | ConvertTo-Json -Depth 6 | Write-Host
    if ($failedVersions.Count -gt 0) { throw "Compatibility validation failed: $($failedVersions -join ', ')" }
} finally {
    Pop-Location
}
