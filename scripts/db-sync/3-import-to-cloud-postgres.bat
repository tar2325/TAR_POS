@echo off
chcp 65001 >nul
if "%~1"=="" (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0import-to-cloud-postgres.ps1"
) else (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0import-to-cloud-postgres.ps1" -SqlFile "%~1"
)
echo.
pause
