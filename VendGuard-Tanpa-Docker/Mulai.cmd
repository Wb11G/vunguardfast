@echo off
setlocal
powershell.exe -NoLogo -NoProfile -File "%~dp0VendGuard-Lokal.ps1" %*
if errorlevel 1 pause
endlocal
