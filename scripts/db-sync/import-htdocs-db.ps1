<#
.SYNOPSIS
  Import ไฟล์ .sql จากเครื่อง htdocs เข้าฐานข้อมูล MariaDB (shop) ของ TAR_POS
  - สำรองฐานข้อมูลเดิมอัตโนมัติก่อน Import เสมอ
  - รองรับ UTF-8 ภาษาไทยสมบูรณ์
#>
param(
  [string]$SqlFile = "",
  [string]$DbHost = "127.0.0.1",
  [int]$DbPort = 3306,
  [string]$DbName = "shop",
  [string]$DbUser = "root",
  [string]$DbPass = ""
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

Write-Host "======================================================" -ForegroundColor Cyan
Write-Host "  TAR_POS <- HTDOCS SQL IMPORTER (MariaDB: $DbName)" -ForegroundColor Cyan
Write-Host "======================================================" -ForegroundColor Cyan

# 1. หากไม่ได้ส่ง path ไฟล์มา ให้หาไฟล์ล่าสุดใน E:\pos\exports หรือ exports/
if ([string]::IsNullOrWhiteSpace($SqlFile)) {
  $searchDirs = @("E:\pos\exports", (Join-Path $PSScriptRoot "exports")) | Where-Object { Test-Path $_ }
  $latest = $searchDirs | ForEach-Object {
    Get-ChildItem -Path $_ -Filter "*.sql" -ErrorAction SilentlyContinue
  } | Where-Object { $_.Name -notlike "*_postgres.sql" -and $_.Name -notlike "tarpos_cloud_*.sql" } |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1

  if ($latest) {
    Write-Host "พบไฟล์ล่าสุด: $($latest.FullName)" -ForegroundColor Yellow
    $inputPath = Read-Host "กด Enter เพื่อใช้ไฟล์นี้ หรือพิมพ์ path ไฟล์ .sql อื่น"
    $SqlFile = if ([string]::IsNullOrWhiteSpace($inputPath)) { $latest.FullName } else { $inputPath.Trim('"') }
  } else {
    $inputPath = Read-Host "ลากไฟล์ .sql มาวางที่นี่แล้วกด Enter"
    $SqlFile = $inputPath.Trim('"')
  }
}

$SqlFile = $SqlFile.Trim('"')
if (-not (Test-Path $SqlFile)) {
  Write-Host "[ERROR] ไม่พบไฟล์: $SqlFile" -ForegroundColor Red
  exit 1
}

# 2. ค้นหา mysql.exe และ mysqldump.exe บนเครื่อง TAR_POS
$mysqlCandidates = @()
$cmd = Get-Command mysql -ErrorAction SilentlyContinue
if ($cmd) { $mysqlCandidates += $cmd.Source }
$mysqlCandidates += @(
  "D:\pos\local-runtime\mariadb-*\bin\mysql.exe",
  "C:\xampp\mysql\bin\mysql.exe",
  "D:\xampp\mysql\bin\mysql.exe",
  "C:\Program Files\MariaDB*\bin\mysql.exe",
  "C:\Program Files\MySQL\MySQL Server*\bin\mysql.exe"
)

$mysqlExe = $null
foreach ($pattern in $mysqlCandidates) {
  $found = Get-Item -Path $pattern -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($found) {
    $mysqlExe = $found.FullName
    break
  }
}

if (-not $mysqlExe) {
  Write-Host "[ERROR] ไม่พบ mysql.exe ในเครื่องนี้" -ForegroundColor Red
  exit 1
}

$mysqldumpExe = Join-Path (Split-Path $mysqlExe -Parent) "mysqldump.exe"
Write-Host "Using mysql : $mysqlExe" -ForegroundColor Gray
Write-Host "Target DB   : $DbUser@${DbHost}:${DbPort}/$DbName" -ForegroundColor Gray
Write-Host "Source SQL  : $SqlFile" -ForegroundColor Yellow

$confirm = Read-Host "`nยืนยัน Import ไฟล์นี้เข้าฐานข้อมูล '$DbName' (ระบบจะสำรองของเดิมไว้ก่อน)? [Y/N]"
if ($confirm -notin @("Y", "y", "yes", "YES")) {
  Write-Host "ยกเลิกการ Import แล้ว" -ForegroundColor Yellow
  exit 0
}

# 3. สำรองฐานข้อมูลเดิมก่อน Import เสมอ
$backupDir = Join-Path $PSScriptRoot "backups"
New-Item -ItemType Directory -Path $backupDir -Force | Out-Null
$backupFile = Join-Path $backupDir "before_import_$(Get-Date -Format 'yyyyMMdd_HHmmss').sql"

if (Test-Path $mysqldumpExe) {
  Write-Host "`n[1/3] กำลังสำรองฐานข้อมูลเดิมไว้ที่: $backupFile" -ForegroundColor Cyan
  $dumpArgs = @("-h", $DbHost, "-P", "$DbPort", "-u", $DbUser, "--default-character-set=utf8mb4", "--single-transaction", "--result-file=$backupFile", $DbName)
  if (-not [string]::IsNullOrEmpty($DbPass)) { $dumpArgs += "--password=$DbPass" }
  $bp = Start-Process -FilePath $mysqldumpExe -ArgumentList $dumpArgs -NoNewWindow -Wait -PassThru
  if ($bp.ExitCode -eq 0) {
    Write-Host "      สำรองข้อมูลเดิมสำเร็จ!" -ForegroundColor Green
  } else {
    Write-Host "      [WARN] สำรองข้อมูลเดิมไม่ได้ (อาจยังไม่มีฐานข้อมูล $DbName)" -ForegroundColor Yellow
  }
}

# 4. สร้าง Database หากยังไม่มี แล้ว Import ไฟล์ .sql
$baseArgs = @("-h", $DbHost, "-P", "$DbPort", "-u", $DbUser, "--default-character-set=utf8mb4")
if (-not [string]::IsNullOrEmpty($DbPass)) { $baseArgs += "--password=$DbPass" }

Write-Host "[2/3] กำลัง Import ข้อมูลเข้าฐานข้อมูล '$DbName'..." -ForegroundColor Cyan
& $mysqlExe @baseArgs -e "CREATE DATABASE IF NOT EXISTS ``$DbName`` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"

# ใช้ cmd /c redirection เพื่อให้ mysql อ่านไฟล์ขนาดใหญ่ได้เร็วและไม่กิน RAM
$passFlag = if ([string]::IsNullOrEmpty($DbPass)) { "" } else { "--password=`"$DbPass`"" }
$importCmd = "`"$mysqlExe`" -h $DbHost -P $DbPort -u $DbUser $passFlag --default-character-set=utf8mb4 $DbName < `"$SqlFile`""
cmd.exe /c $importCmd
if ($LASTEXITCODE -ne 0) {
  Write-Host "[ERROR] Import ล้มเหลว (Exit Code: $LASTEXITCODE)" -ForegroundColor Red
  Write-Host "สามารถกู้คืนของเดิมได้จาก: $backupFile" -ForegroundColor Yellow
  exit 1
}

# 5. สรุปจำนวนข้อมูลหลัง Import
Write-Host "`n[3/3] ตรวจสอบจำนวนข้อมูลในฐานข้อมูล '$DbName' หลัง Import:" -ForegroundColor Cyan
$summarySql = @"
SELECT 'category (หมวดหมู่)' AS TableName, COUNT(*) AS TotalRows FROM category
UNION ALL SELECT 'product (สินค้าไม่รวมแถวระบบ)', COUNT(*) FROM product WHERE product_id > 2
UNION ALL SELECT 'product_uom (บาร์โค้ดแพ็ค)', COUNT(*) FROM product_uom
UNION ALL SELECT 'users (ผู้ใช้งาน)', COUNT(*) FROM users
UNION ALL SELECT 'pos_session (กะการขาย)', COUNT(*) FROM pos_session
UNION ALL SELECT 'orders (บิลขาย)', COUNT(*) FROM orders;
"@
& $mysqlExe @baseArgs $DbName -e $summarySql

Write-Host "`n[SUCCESS] Import เสร็จสมบูรณ์! รีเฟรชหน้า TAR_POS เพื่อใช้งานข้อมูลใหม่ได้ทันที" -ForegroundColor Green
