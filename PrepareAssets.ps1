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
Copy-Item src/viewer/catalog.txt,src/viewer/*.specs $catalog
$icons=New-Item -ItemType Directory -Force (Join-Path $Destination 'icons')
Copy-Item src/viewer/simcAplLab.svg,src/viewer/simcReport.svg $icons.FullName
Copy-Item SimCTools/SuiteRun.exe,template.txt,src/report.html $assets

foreach ($relative in Get-Content template.txt) {
    # Gradle filters hidden VCS files even when merging JARs.
    $resource=if ($relative -eq '.gitignore') { 'guardian-ignore.txt' } else { $relative }
    $target=Join-Path $assets "template/$resource"
    New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
    Copy-Item -LiteralPath "examples/Guardian/$relative" -Destination $target
}
