param(
    [Parameter(Mandatory=$true)][string]$JavaHome,
    [Parameter(Mandatory=$true)][string]$RuntimeClasspathFile,
    [Parameter(Mandatory=$true)][string]$ClientJar,
    [Parameter(Mandatory=$true)][string]$CloudSkinLoaderJar,
    [Parameter(Mandatory=$true)][string]$TweakermoreJar,
    [Parameter(Mandatory=$true)][string]$MalilibJar,
    [Parameter(Mandatory=$true)][string]$ReportDirectory
)
$ErrorActionPreference = 'Stop'
# classpath 文件须包含对应官方游戏运行库及 Fabric Loader/Mixin 的绝对路径，不含游戏 JAR。
$runtime = (Get-Content -LiteralPath $RuntimeClasspathFile -Raw).Trim()
$client = (Resolve-Path -LiteralPath $ClientJar).Path
$mods = @($CloudSkinLoaderJar, $TweakermoreJar, $MalilibJar) | ForEach-Object { (Resolve-Path -LiteralPath $_).Path }
New-Item -ItemType Directory -Force -Path $ReportDirectory | Out-Null
$report = (Resolve-Path -LiteralPath $ReportDirectory).Path
$classes = Join-Path $report 'classes'
New-Item -ItemType Directory -Force -Path $classes | Out-Null
& (Join-Path $JavaHome 'bin/javac.exe') --release 21 -cp $runtime -d $classes (Join-Path $PSScriptRoot 'TweakermoreLinkSmoke.java')
if ($LASTEXITCODE -ne 0) { throw '联合测试编译失败。' }
Push-Location -LiteralPath $report
try {
    & (Join-Path $JavaHome 'bin/java.exe') '-Xverify:all' '-Dfabric.noGui=true' '-Djava.awt.headless=true' "-Dfabric.addMods=$($mods -join ';')" "-Dfabric.gameJarPath=$client" -cp "$classes;$runtime;$client" TweakermoreLinkSmoke $report *> 'joint-load.log'
    $code = $LASTEXITCODE
} finally { Pop-Location }
if ($code -ne 0 -or !(Select-String -LiteralPath (Join-Path $report 'joint-load.log') -Pattern '^TWEAKERMORE_LINK_OK ' -Quiet)) {
    throw "联合类加载失败，参阅 $report/joint-load.log"
}
Write-Output 'TWEAKERMORE_LINK_OK（仅类加载检查，不代表游戏内功能验证）'
