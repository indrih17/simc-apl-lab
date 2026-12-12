param([Parameter(Mandatory=$true)][string]$Idea,[Parameter(Mandatory=$true)][string]$Jar)
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot)
$trial=Join-Path $env:TEMP ("Lab plugin "+[guid]::NewGuid())
New-Item -ItemType Directory $trial | Out-Null
$cp="$Jar;$Idea\lib\*;$Idea\plugins\jcef-plugin\lib\modules\*"
& "$Idea\jbr\bin\javac.exe" -encoding UTF-8 -proc:none -cp $cp -d $trial tests/SimcTest.java tests/LabFilesTest.java tests/UpgradeTest.java
if($LASTEXITCODE){throw 'Plugin test compilation failed'}
foreach($test in 'LabFilesTest','UpgradeTest','SimcTest'){
    [string[]]$params=if($test -eq 'SimcTest'){@('Suite','examples')}else{@($trial)}
    & "$Idea\jbr\bin\java.exe" -ea "-Djava.awt.headless=true" "-Didea.home.path=$Idea" -cp "$trial;$cp" "lab.simc.$test" @params
    if($LASTEXITCODE){throw "$test failed"}
}
