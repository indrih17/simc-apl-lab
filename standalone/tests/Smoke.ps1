param([string]$Simc,[switch]$Long)
$ErrorActionPreference='Stop'
Remove-Item Env:SIMC_EXE -ErrorAction SilentlyContinue
$root=Split-Path $PSScriptRoot
$trial=Join-Path $env:TEMP ("APL Lab test "+[Guid]::NewGuid().ToString())
New-Item -ItemType Directory "$trial\SimCTools" -Force|Out-Null
Copy-Item "$root\Suite","$root\examples" $trial -Recurse
Copy-Item "$root\SimCTools\config.ini","$root\SimCTools\SuiteRun.exe" "$trial\SimCTools"
Set-Location $trial
$PSNativeCommandUseErrorActionPreference=$false
function Require-Lab($ok,$msg){if(!$ok){throw $msg}}
function Invoke-Lab([string]$mode,[int]$expected=0){
  & .\SimCTools\SuiteRun.exe $mode --no-open >output.log 2>error.log
  if($LASTEXITCODE -ne $expected){throw (Get-Content error.log -Raw)}
  if($expected){$global:LASTEXITCODE=0;return}
  $dir=(Get-ChildItem reports -Directory|Where-Object Name -Match '^\d'|Sort-Object Name -Descending|Select-Object -First 1).FullName
  Require-Lab (Test-Path "$dir\index.html") 'No summary'
  if(Test-Path "$dir\Suite\scenarios\M+.simc"){Require-Lab ((Get-FileHash "$dir\Suite\scenarios\M+.simc").Hash -eq (Get-FileHash "Suite\scenarios\M+.simc").Hash) 'Route snapshot mismatch'}
  Require-Lab (!(Test-Path "$dir\lab.json") -and !(Test-Path "$dir\apl.txt")) 'Redundant summary files'
  $html=Get-Content "$dir\index.html" -Raw -Encoding utf8
  $payload=[regex]::Match($html,'<script id="data" type="application/json">(.*?)</script>').Groups[1].Value
  return ($payload|ConvertFrom-Json)
}
Invoke-Lab quick 1
Require-Lab ((Get-Content error.log -Raw) -match 'Place simc') 'Missing engine feedback'
if(!$Simc){Write-Output 'Missing engine handled';return}
Copy-Item $Simc SimCTools\simc.exe
$settings=Get-Content Suite\settings.txt -Raw
if(!$Long){$settings=$settings.Replace('full=3000','full=12').Replace('quick=100','quick=8')}
$settings|Set-Content Suite\settings.txt -Encoding ascii
$initial=Invoke-Lab quick
Require-Lab ($initial.scenarios.Count -eq 3 -and $initial.scenarios[0].spec -eq 'Guardian Druid' -and $initial.scenarios[2].duration -eq 1765) 'Guardian or route'

Copy-Item examples\Frost\config.ini SimCTools\config.local.ini
$frost=Invoke-Lab full
Require-Lab ($frost.scenarios[0].spec -eq 'Frost Mage' -and $frost.scenarios[0].actors.Count -eq 2) 'Frost'

Copy-Item SimCTools\config.ini SimCTools\config.local.ini -Force
Require-Lab (($initial.scenarios.id -join ',') -eq '1T,5T,M+') 'Default order'
$raid=Get-Content Suite\scenarios\raid.simc -Raw
Require-Lab (($initial.scenarios.duration -join ',') -eq '300,300,1765') 'Default durations'
$raid.Replace('$(lab_targets)=1,5','$(lab_targets)=1,5:120,8:60') | Set-Content Suite\scenarios\raid.simc
$timed=Invoke-Lab quick
Require-Lab (($timed.scenarios.id -join ',') -eq '1T,5T,8T,M+' -and ($timed.scenarios.duration -join ',') -eq '300,120,60,1765') 'Per-target timers'
$raid.Replace('$(lab_targets)=1,5','$(lab_targets)=1,2,5') | Set-Content Suite\scenarios\raid.simc
$raid.Replace('$(lab_targets)=1,5','desired_targets=8') | Set-Content Suite\scenarios\8T.simc
$auto=Invoke-Lab quick
Require-Lab (($auto.scenarios.id -join ',') -eq '1T,2T,5T,M+,8T') 'Auto discovery'
$raid.Replace('$(lab_targets)=1,5','desired_targets=5').Replace('$(lab_character)=raid','$(lab_character)=mythic_plus') | Set-Content Suite\scenarios\Cleave.simc
function Set-ScenarioRows([string]$rows){
  ($settings -replace '(?s)scenarios=\[.*?\]',("scenarios=[`n"+$rows+"`n]"))|Set-Content Suite\settings.txt -Encoding ascii
}
foreach($case in @(
  @("raid,`n    #M+,`netc., # include others",'1T,2T,5T,8T,Cleave'),
  @("#    raid,`nM+,`netc.",'M+,8T,Cleave'),
  @("5T,`n# M+,`n# etc., # last disabled",'5T'),
  @("raid,`n # 2T,`netc.,`n#M+,",'1T,5T,8T,Cleave'),
  @("M+,`n1T,`n# etc.,",'M+,1T')
)){
  Set-ScenarioRows $case[0]
  $result=Invoke-Lab quick
  Require-Lab (($result.scenarios.id -join ',') -eq $case[1]) ("Selection "+$case[1])
}
foreach($case in @("raid,`nRAID,", "etc.,`netc.,", "#raid,`n#etc.,", "etc,", "raid,`netc,`netc.,", "etc..,", "raid.,", "raid,,", "missing,")){
  Set-ScenarioRows $case
  Invoke-Lab quick 1
}
$settings|Set-Content Suite\settings.txt -Encoding ascii
foreach($badTargets in '1,0','1,1','1,8','1,-2','1,,2','1,2.5','1,5:','1,5:0','1,5:-1','1,5:1:2','1,5:1.5','1,1:120'){
  $raid.Replace('$(lab_targets)=1,5','$(lab_targets)='+$badTargets) | Set-Content Suite\scenarios\raid.simc
  Invoke-Lab quick 1
}
$raid | Set-Content Suite\scenarios\raid.simc
Add-Content Suite\comparisons.simc "`ncopy=Second_test`nactions=auto_attack`nactions+=/mangle"
($settings -replace '(?s)scenarios=\[.*?\]','scenarios=Cleave,M+').Replace('threads=auto','threads=2')|Set-Content Suite\settings.txt -Encoding ascii
$extra=Invoke-Lab quick
Require-Lab ($extra.scenarios.Count -eq 2 -and $extra.scenarios[0].id -eq 'Cleave' -and $extra.scenarios[0].actors.Count -eq 3 -and $extra.scenarios[0].actors.name -contains 'Second_test') 'Multiple comparisons in one file'
Require-Lab (($extra.metrics -join ',') -eq 'dps,prioritydps') 'Report metrics'
Require-Lab (Test-Path "reports\$($initial.id)\Suite\details.simc") 'Shared options'
Require-Lab ($extra.threads -eq 2) 'Thread allocation'
foreach($bad in 'threads=0','iterations_quick=0','scenarios=missing','scenarios=1T,1t','report_viewer=invalid','iterations_full=0'){
  $key=$bad.Split('=')[0]
  (($settings -replace '(?s)scenarios=\[.*?\]','scenarios=all') -replace "(?m)^$key=.*$",$bad)|Set-Content Suite\settings.txt -Encoding ascii
  Invoke-Lab quick 1
}
$settings|Set-Content Suite\settings.txt -Encoding ascii
Add-Content SimCTools\config.local.ini '[characters]'
Invoke-Lab quick 1
Require-Lab ((Get-Content error.log -Raw) -match 'characters') 'Duplicate section'
(Get-Content SimCTools\config.ini -Raw).Replace('Suite/apl.simc','../apl.simc')|Set-Content SimCTools\config.local.ini -Encoding ascii
Invoke-Lab quick 1
Require-Lab ((Get-Content error.log -Raw) -match 'Unsafe path') 'Traversal'
Write-Output "Integration checks passed in $trial"
