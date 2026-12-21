@echo off
cd /d "%~dp0"
if not exist SimCTools mkdir SimCTools
"%WINDIR%\Microsoft.NET\Framework64\v4.0.30319\csc.exe" /nologo /optimize+ /r:System.Web.Extensions.dll /resource:src\report.html,report /out:SimCTools\SuiteRun.exe src\SuiteRun.cs src\Scheduler.cs src\Replay.cs src\Controls.cs
exit /b %errorlevel%
