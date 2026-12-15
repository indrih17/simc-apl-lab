param([string]$Idea="$HOME\AppData\Local\Programs\IntelliJ IDEA")
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$classes=Join-Path $PSScriptRoot ("build\"+[Guid]::NewGuid().ToString())
& .\PrepareAssets.ps1 -Destination $classes
$cp="$Idea\lib\*;$Idea\plugins\jcef-plugin\lib\modules\*"
& "$Idea\jbr\bin\javac.exe" -encoding UTF-8 -Xlint:deprecation -Werror -proc:none -cp $cp -d $classes (Get-ChildItem src/viewer/*.java).FullName
if($LASTEXITCODE){throw 'Java compilation failed'}
$out=Join-Path $PSScriptRoot 'SimCTools\SimCReports.jar'
[IO.Compression.ZipFile]::CreateFromDirectory($classes,"$classes.jar")
Copy-Item "$classes.jar" $out -Force
& .\tests\Plugin.ps1 -Idea $Idea -Jar $out
Write-Output $out
