@echo off
chcp 65001 >nul
echo ==========================================================
echo   START TAR_POS BACKEND (CLOUD POSTGRESQL + LOCAL XP-58)
echo ==========================================================
powershell -NoProfile -ExecutionPolicy Bypass -Command ^
  "$envFile = Join-Path '%~dp0' '.env.cloud'; " ^
  "if (-not (Test-Path $envFile)) { Write-Host '[ERROR] กรุณาสร้างไฟล์ .env.cloud (ดูตัวอย่างจาก .env.cloud.example)' -ForegroundColor Red; exit 1 }; " ^
  "$url = (Get-Content $envFile | Where-Object { $_ -match '^\s*CLOUD_DATABASE_URL\s*=' } | Select-Object -First 1) -replace '^\s*CLOUD_DATABASE_URL\s*=\s*',''; " ^
  "$url = $url.Trim().Trim('\"'); " ^
  "$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-21.0.12.101-hotspot'; " ^
  "$env:PATH = \"$env:JAVA_HOME\bin;$env:PATH\"; " ^
  "$env:SPRING_PROFILES_ACTIVE = 'prod'; " ^
  "$env:SPRING_DATASOURCE_URL = $url; " ^
  "Set-Location (Resolve-Path (Join-Path '%~dp0' '..\..\backend')); " ^
  ".\mvnw.cmd spring-boot:run"
pause
