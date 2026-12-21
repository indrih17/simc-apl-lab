param([Parameter(Mandatory)][string]$Idea,[Parameter(Mandatory)][string]$Jar)
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot)
$trial=Join-Path $env:TEMP ("Lab plugin "+[guid]::NewGuid())
$cp="$Jar;$Idea\lib\*;$Idea\plugins\jcef-plugin\lib\modules\*"
$tests=Get-ChildItem "$PSScriptRoot/*Test.java"
& "$Idea\jbr\bin\javac.exe" -encoding UTF-8 -proc:none -cp $cp -d $trial $tests.FullName
if ($LASTEXITCODE) { throw 'Test compilation failed' }
foreach ($test in $tests.BaseName) {
    $params=@(switch ($test) {
        SimcTest { 'examples/Guardian/Suite' }
        ReportStoreTest { }
        default { New-Item -ItemType Directory "$trial/$test" | Select-Object -ExpandProperty FullName }
    })
    $opens=if($test -eq "EffectTest"){@("--add-opens=java.desktop/javax.swing=ALL-UNNAMED","--add-opens=java.desktop/javax.swing.plaf.basic=ALL-UNNAMED")}else{@()}
    & "$Idea\jbr\bin\java.exe" -ea @opens "-Djava.awt.headless=true" "-Didea.home.path=$Idea" -cp "$trial;$cp" "lab.simc.$test" @params
    if ($LASTEXITCODE) { throw "$test failed" }
    Write-Output "Passed $test"
}
