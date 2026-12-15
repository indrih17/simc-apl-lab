param([Parameter(Mandatory=$true)][string]$Destination)
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
& .\Build.cmd
if($LASTEXITCODE){throw 'Runner build failed'}
New-Item -ItemType Directory -Force (Join-Path $Destination "colorSchemes") | Out-Null
Copy-Item src/viewer/colorSchemes/*.xml (Join-Path $Destination "colorSchemes") -Force
$assets=Join-Path $Destination 'lab/assets'
$template=Join-Path $assets 'template'
New-Item -ItemType Directory -Force $template | Out-Null
$paths=@('SimCTools/apl-lab.marker','SimCTools/config.ini','Suite/settings.txt',
    'Suite/apl.simc','Suite/details.simc','Suite/comparisons.simc','Suite/characters/raid.simc',
    'Suite/characters/mythic_plus.simc','Suite/scenarios/raid.simc','Suite/scenarios/M+.simc','.gitignore')
foreach($rel in $paths){
    $target=Join-Path $template $rel
    New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
    Copy-Item -LiteralPath $rel -Destination $target -Force
}
$settings=Join-Path $template 'Suite/settings.txt'
(Get-Content $settings -Raw).Replace('report_viewer=browser','report_viewer=idea') | Set-Content $settings -NoNewline -Encoding utf8NoBOM
$paths | Set-Content (Join-Path $assets 'template.txt') -Encoding utf8NoBOM
Copy-Item SimCTools/SuiteRun.exe $assets -Force
New-Item -ItemType Directory -Force (Join-Path $Destination 'META-INF') | Out-Null
Copy-Item src/viewer/plugin.xml (Join-Path $Destination 'META-INF/plugin.xml') -Force

Copy-Item src/viewer/pluginIcon.svg (Join-Path $Destination 'META-INF/pluginIcon.svg') -Force
Copy-Item LICENSE,THIRD_PARTY.md (Join-Path $Destination "META-INF") -Force
