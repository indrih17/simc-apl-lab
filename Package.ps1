param([string]$OutDir=(Join-Path $PSScriptRoot 'build'))
$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
New-Item -ItemType Directory -Force $OutDir|Out-Null
$version=([xml](Get-Content "$PSScriptRoot/src/viewer/plugin.xml" -Raw)).'idea-plugin'.version
$shared=@(
 'Quick.cmd','Full.cmd','README.md','docs/quick.png','src/viewer/pluginIcon.svg','LICENSE','THIRD_PARTY.md','gradle/LICENSE','gradle/NOTICE','.gitignore','.gitattributes',
 '.run/SimC_Quick.run.xml','.run/SimC_Full.run.xml',
 'SimCTools/config.ini','SimCTools/apl-lab.marker',
 'Suite/settings.txt','Suite/apl.simc','Suite/comparisons.simc',
 'Suite/characters/raid.simc','Suite/characters/mythic_plus.simc',
 'Suite/details.simc','Suite/scenarios/raid.simc',
 'Suite/scenarios/M+.simc',
 'examples/Frost/config.ini','examples/Frost/frost.simc','examples/Frost/apl.simc','examples/Frost/comparisons.simc'
)
$src=@('src/viewer/colorSchemes/SimcLight.xml','src/viewer/colorSchemes/SimcDark.xml','src/SuiteRun.cs','src/report.html','src/viewer/EngineSettings.java','src/viewer/LabFiles.java','src/viewer/WorkspaceUpgrade.java','tests/UpgradeTest.java','src/viewer/LabRun.java','src/viewer/LabWizard.java','src/viewer/Reports.java','src/viewer/Simc.java','tests/SimcTest.java','src/viewer/plugin.xml','tests/Preview.ps1','tests/quick-demo.json',
 'build.gradle.kts','settings.gradle.kts','gradlew','gradlew.bat','gradle/wrapper/gradle-wrapper.jar','gradle/wrapper/gradle-wrapper.properties',
 'PrepareAssets.ps1','tests/LabFilesTest.java','tests/Plugin.ps1','tests/ExternalEngine.ps1','Build.cmd','BuildPlugin.ps1','Package.ps1','tests/Smoke.ps1','tests/report.cjs','.github/workflows/check.yml')
function New-LabArchive([string]$kind,[string[]]$items){
  $file=Join-Path $OutDir "SimC-APL-Lab-$version-$kind.zip"
  $tmp=Join-Path $OutDir ([Guid]::NewGuid().ToString()+'.zip')
  $zip=[IO.Compression.ZipFile]::Open($tmp,[IO.Compression.ZipArchiveMode]::Create)
  try {
    foreach($item in $items){
      $path=Join-Path $PSScriptRoot $item
      if(!(Test-Path -LiteralPath $path -PathType Leaf)){throw "Missing $item"}
      [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$path,"SimC APL Lab/$item")
    }
  }finally{$zip.Dispose()}
  Copy-Item -LiteralPath $tmp -Destination $file -Force
  Remove-Item -LiteralPath $tmp
  Write-Output $file
}
New-LabArchive 'Windows' ($shared+@('SimCTools/SuiteRun.exe','SimCTools/SimCReports.jar'))
New-LabArchive 'Source' ($shared+$src)
