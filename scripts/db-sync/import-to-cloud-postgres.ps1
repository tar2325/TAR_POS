<#
.SYNOPSIS
  แปลงไฟล์ .sql จาก htdocs (MySQL/MariaDB) เป็น PostgreSQL และ Import ขึ้น Cloud PostgreSQL ของ TAR_POS
  รองรับ Render / Neon / Supabase โดยไม่ต้องติดตั้ง psql
#>
param(
  [string]$SqlFile = "",
  [string]$CloudDbUrl = ""
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$scriptDir = $PSScriptRoot
$repoRoot = Resolve-Path (Join-Path $scriptDir "..\..")
$backendDir = Join-Path $repoRoot "backend"
$envCloudFile = Join-Path $scriptDir ".env.cloud"

Write-Host "==========================================================" -ForegroundColor Cyan
Write-Host "  HTDOCS (.sql) -> TAR_POS CLOUD POSTGRESQL IMPORTER" -ForegroundColor Cyan
Write-Host "==========================================================" -ForegroundColor Cyan

# 1. โหลด CLOUD_DATABASE_URL จาก .env.cloud (ถ้ามี)
if ([string]::IsNullOrWhiteSpace($CloudDbUrl) -and (Test-Path $envCloudFile)) {
  Get-Content $envCloudFile | ForEach-Object {
    if ($_ -match '^\s*CLOUD_DATABASE_URL\s*=\s*(.+)$') {
      $CloudDbUrl = $Matches[1].Trim().Trim('"')
    }
  }
}

if ([string]::IsNullOrWhiteSpace($CloudDbUrl)) {
  Write-Host "`nยังไม่ได้ตั้งค่า CLOUD_DATABASE_URL (Render / Neon / Supabase External Database URL)" -ForegroundColor Yellow
  Write-Host "ตัวอย่าง: postgresql://pos_user:xxxxx@dpg-xxxx.singapore-postgres.render.com/pos_db" -ForegroundColor Gray
  $CloudDbUrl = (Read-Host "วาง Cloud PostgreSQL URL ที่นี่แล้วกด Enter").Trim().Trim('"')
  if ([string]::IsNullOrWhiteSpace($CloudDbUrl)) {
    Write-Host "[ERROR] ต้องระบุ CLOUD_DATABASE_URL" -ForegroundColor Red
    exit 1
  }
  $save = Read-Host "บันทึก URL นี้ไว้ใน .env.cloud เพื่อใช้ครั้งต่อไปไหม? [Y/N]"
  if ($save -in @("Y", "y", "yes", "YES")) {
    "CLOUD_DATABASE_URL=$CloudDbUrl" | Set-Content -Path $envCloudFile -Encoding UTF8
    Write-Host "บันทึกไว้ที่ $envCloudFile เรียบร้อย" -ForegroundColor Green
  }
}

# 2. เลือกไฟล์ .sql ต้นทางจาก htdocs
if ([string]::IsNullOrWhiteSpace($SqlFile)) {
  $searchDirs = @("E:\pos\exports", (Join-Path $scriptDir "exports")) | Where-Object { Test-Path $_ }
  $latest = $searchDirs | ForEach-Object {
    Get-ChildItem -Path $_ -Filter "*.sql" -ErrorAction SilentlyContinue
  } | Where-Object { $_.Name -notlike "*_postgres.sql" -and $_.Name -notlike "tarpos_cloud_*.sql" } |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1

  if ($latest) {
    Write-Host "`nพบไฟล์ล่าสุด: $($latest.FullName)" -ForegroundColor Yellow
    $inputPath = Read-Host "กด Enter เพื่อใช้ไฟล์นี้ หรือวาง path ไฟล์ .sql อื่น"
    $SqlFile = if ([string]::IsNullOrWhiteSpace($inputPath)) { $latest.FullName } else { $inputPath.Trim('"') }
  } else {
    $inputPath = Read-Host "`nลากไฟล์ .sql จากเครื่อง htdocs มาวางที่นี่แล้วกด Enter"
    $SqlFile = $inputPath.Trim('"')
  }
}

$SqlFile = $SqlFile.Trim('"')
if (-not (Test-Path $SqlFile)) {
  Write-Host "[ERROR] ไม่พบไฟล์: $SqlFile" -ForegroundColor Red
  exit 1
}

# 3. แปลง MySQL dump -> TAR_POS PostgreSQL SQL
$pgSqlDir = if (Test-Path "E:\pos\exports") { "E:\pos\exports" } else { Join-Path $scriptDir "exports" }
New-Item -ItemType Directory -Path $pgSqlDir -Force | Out-Null
$pgSqlFile = Join-Path $pgSqlDir ("tarpos_cloud_" + (Get-Date -Format "yyyyMMdd_HHmmss") + ".sql")

Write-Host "`n[1/2] กำลังแปลงข้อมูล htdocs (MySQL) -> TAR_POS (PostgreSQL)..." -ForegroundColor Cyan
node (Join-Path $scriptDir "convert-htdocs-to-postgres.mjs") $SqlFile $pgSqlFile
if ($LASTEXITCODE -ne 0) {
  Write-Host "[ERROR] แปลงไฟล์ SQL ไม่สำเร็จ" -ForegroundColor Red
  exit 1
}

# 4. ยืนยันก่อนเขียนทับฐานข้อมูล Cloud
$maskedUrl = $CloudDbUrl -replace '://([^:]+):([^@]+)@', '://$1:****@'
Write-Host "`nปลายทาง Cloud DB : $maskedUrl" -ForegroundColor Yellow
Write-Host "ไฟล์ PostgreSQL   : $pgSqlFile" -ForegroundColor Yellow
$confirm = Read-Host "ยืนยัน Import ข้อมูลชุดนี้ขึ้น Cloud PostgreSQL (จะแทนที่สินค้า/หมวดหมู่/บิลเดิมบน Cloud)? [Y/N]"
if ($confirm -notin @("Y", "y", "yes", "YES")) {
  Write-Host "ยกเลิกการอัปโหลดขึ้น Cloud แล้ว (เก็บไฟล์แปลงไว้ที่ $pgSqlFile)" -ForegroundColor Yellow
  exit 0
}

# 5. ค้นหา Java 21 โดยเฉพาะ (ไม่ใช้ JAVA_HOME เดิมที่เป็น JDK 17) แล้วรัน CloudSqlRunner
$jdk21 = @(
  "C:\Program Files\Microsoft\jdk-21*",
  "C:\Program Files\Eclipse Adoptium\jdk-21*",
  "C:\Program Files\Java\jdk-21*",
  "$env:USERPROFILE\.jdks\*21*"
) | ForEach-Object { Get-Item $_ -ErrorAction SilentlyContinue } | Select-Object -First 1

$javaExe = "java"
if ($jdk21) {
  $env:JAVA_HOME = $jdk21.FullName
  $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
  $javaExe = Join-Path $jdk21.FullName "bin\java.exe"
}

Write-Host "`n[2/2] กำลังอัปโหลดข้อมูลเข้า Cloud PostgreSQL (Java: $javaExe)..." -ForegroundColor Cyan
Push-Location $backendDir
try {
  & .\mvnw.cmd -q test-compile dependency:build-classpath "-Dmdep.outputFile=target/cp.txt"
  if ($LASTEXITCODE -ne 0) { throw "Maven compile/classpath failed" }
  $cp = (Get-Content "target/cp.txt" -Raw).Trim() + ";target/classes"
  & $javaExe -cp $cp com.pos.backend.util.CloudSqlRunner $CloudDbUrl $pgSqlFile
  if ($LASTEXITCODE -ne 0) { throw "CloudSqlRunner failed" }
} finally {
  Pop-Location
}

Write-Host "`n[SUCCESS] นำเข้าข้อมูลจาก htdocs ขึ้น Cloud PostgreSQL ของ TAR_POS สำเร็จ!" -ForegroundColor Green
