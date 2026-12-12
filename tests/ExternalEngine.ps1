param([Parameter(Mandatory=$true)][string]$Simc)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$false
$root=Split-Path $PSScriptRoot
$trial=Join-Path $env:TEMP ("Engine test "+[guid]::NewGuid())
$project=Join-Path $trial "New project"
$engine=Join-Path $trial "Local build\simc.exe"
New-Item -ItemType Directory -Force (Split-Path $engine) | Out-Null
[IO.Compression.ZipFile]::ExtractToDirectory("$root/SimCTools/SimCReports.jar","$trial/plugin")
$runner="$trial/plugin/lab/assets/SuiteRun.exe"
Copy-Item "$trial/plugin/lab/assets/template" $project -Recurse
$settings="$project/Suite/settings.txt"
(Get-Content $settings -Raw).Replace('quick=100','quick=8') | Set-Content $settings -NoNewline
function Invoke-TestEngine {
    $out=& $runner quick --project $project --simc $engine 2>&1
    if($LASTEXITCODE -or !($out -match 'APL Lab panel: ')){ throw ($out -join [Environment]::NewLine) }
    $report=($out | Where-Object {$_ -like 'APL Lab panel: *'}) -replace '^APL Lab panel: ',''
    $html=Get-Content $report -Raw
    $data=[regex]::Match($html,'<script id="data" type="application/json">(.*?)</script>').Groups[1].Value | ConvertFrom-Json
    if($data.engineHash -ne (Get-FileHash $engine).Hash){throw 'Wrong build recorded'}
    if(($data.scenarios.id -join ',') -ne '1T,5T,M+'){throw 'Wrong scenario selection'}
    Write-Host "Engine $($data.engineHash) / SimC $($data.scenarios[0].version)"
    & node "$root/tests/report.cjs" $report | Out-Host
    if($LASTEXITCODE){throw 'Report test failed'}
}
Copy-Item $Simc $engine
Invoke-TestEngine
# Replace only our temporary copy with a recognisable test executable.
'class Replacement { static int Main(){System.Console.WriteLine("Replacement build");return 73;} }' | Set-Content "$trial\Replacement.cs"
& "$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe" /nologo "/out:$engine" "$trial\Replacement.cs"
if($LASTEXITCODE){throw 'Fixture compilation failed'}
$out=& $runner quick --project $project --simc $engine 2>&1
if($LASTEXITCODE -ne 1 -or !($out -match '1T exit 73')){throw 'Replacement was not launched'}
Copy-Item $Simc $engine -Force
Invoke-TestEngine
Copy-Item $Simc "$project/SimCTools/simc.exe"
$out=& $runner quick --project $project --simc "$trial/missing.exe" 2>&1
if($LASTEXITCODE -ne 1 -or !($out -match 'missing.exe')){throw 'Unexpected engine fallback'}
Write-Output 'External engine, replacement, restoration and missing path checks passed'
