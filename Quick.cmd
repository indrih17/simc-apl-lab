@echo off
cd /d "%~dp0"
if not exist "SimCTools\SuiteRun.exe" (
  echo Build the runner with Build.cmd or download the release ZIP.
  pause
  exit /b 1
)
"SimCTools\SuiteRun.exe" quick --standalone
set "rc=%errorlevel%"
if not "%rc%"=="0" pause
exit /b %rc%
