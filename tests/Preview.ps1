param([string]$Browser="$env:ProgramFiles\Google\Chrome\Application\chrome.exe")
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot
$render=Join-Path $root 'build/preview'
New-Item -ItemType Directory -Force $render | Out-Null
$template=Get-Content "$root/src/report.html" -Raw
$data=Get-Content "$PSScriptRoot/quick-demo.json" -Raw
$html=Join-Path $render 'index.html'
$template.Replace('@@TITLE@@','SimC APL Lab').Replace('@@DATA@@',$data) | Set-Content $html -NoNewline
& node "$PSScriptRoot/report.cjs" $html
if ($LASTEXITCODE) {throw 'Report rendering test failed'}
$png=Join-Path $render 'quick.png'
$profile=Join-Path $env:TEMP ([guid]::NewGuid().ToString())
$url=[Uri]::new($html).AbsoluteUri
$process=Start-Process -FilePath $Browser -WindowStyle Hidden -ArgumentList @(
    '--headless','--disable-gpu','--no-first-run','--disable-background-networking',
    "--user-data-dir=""$profile""",'--window-size=1100,675',"--screenshot=""$png""",$url
) -PassThru -Wait
if ($process.ExitCode -or !(Test-Path $png)) {throw 'Screenshot failed'}
