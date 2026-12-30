@echo off
chcp 65001 >nul
if "%~1"=="" (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0import-htdocs-db.ps1"
) else (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0import-htdocs-db.ps1" -SqlFile "%~1"
)
echo.
pause
