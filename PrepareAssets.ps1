param([Parameter(Mandatory)][string]$Destination)
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
& .\Build.cmd
if ($LASTEXITCODE) { throw 'Runner build failed' }
$assets=Join-Path $Destination 'lab/assets'
$meta=Join-Path $Destination 'META-INF'
$catalog=Join-Path $Destination 'lab/simc'
New-Item -ItemType Directory -Force $assets,$meta,$catalog | Out-Null
Copy-Item src/viewer/plugin.xml,src/viewer/pluginIcon.svg,LICENSE,THIRD_PARTY.md $meta
Copy-Item src/viewer/catalog.txt $catalog
Copy-Item SimCTools/SuiteRun.exe,template.txt $assets
foreach ($relative in Get-Content template.txt) {
    $target=Join-Path $assets "template/$relative"
    New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
    Copy-Item -LiteralPath "examples/Guardian/$relative" -Destination $target
}
