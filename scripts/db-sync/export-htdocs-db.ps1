<#
.SYNOPSIS
  Export ฐานข้อมูล MariaDB / MySQL ของ htdocs (QuickPOS) เป็นไฟล์ .sql (UTF-8)
  สามารถก๊อปไฟล์นี้พร้อม 1-export-htdocs-db.bat ไปดับเบิลคลิกที่เครื่องต้นทางได้เลย
#>
param(
  [string]$DbHost = "127.0.0.1",
  [int]$DbPort = 3306,
  [string]$DbName = "shop",
  [string]$DbUser = "root",
  [string]$DbPass = "",
  [string]$OutputDir = "",
  [switch]$CatalogOnly
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

Write-Host "======================================================" -ForegroundColor Cyan
Write-Host "  HTDOCS (QuickPOS) -> SQL EXPORTER FOR TAR_POS" -ForegroundColor Cyan
Write-Host "======================================================" -ForegroundColor Cyan

# 1. ลองอ่านค่าจาก .env ของ htdocs หากพบในเครื่อง
$envCandidates = @(
  "C:\xampp\htdocs\shop\qp2backend\.env",
  "D:\xampp\htdocs\shop\qp2backend\.env",
  "D:\pos\htdocs\shop\qp2backend\.env",
  (Join-Path $PSScriptRoot "..\..\htdocs\shop\qp2backend\.env")
)

foreach ($envPath in $envCandidates) {
  if (Test-Path $envPath) {
    Write-Host "Found .env: $envPath" -ForegroundColor Gray
    Get-Content $envPath | ForEach-Object {
      if ($_ -match '^\s*DB_HOST\s*=\s*(.+)$')     { $DbHost = $Matches[1].Trim().Trim('"') }
      if ($_ -match '^\s*DB_PORT\s*=\s*(\d+)$')    { $DbPort = [int]$Matches[1].Trim() }
      if ($_ -match '^\s*DB_DATABASE\s*=\s*(.+)$') { $DbName = $Matches[1].Trim().Trim('"') }
      if ($_ -match '^\s*DB_USERNAME\s*=\s*(.+)$') { $DbUser = $Matches[1].Trim().Trim('"') }
      if ($_ -match '^\s*DB_PASSWORD\s*=\s*(.*)$') { $DbPass = $Matches[1].Trim().Trim('"') }
    }
    break
  }
}

# 2. ค้นหา mysqldump.exe อัตโนมัติ (XAMPP / MariaDB portable / PATH)
$dumpCandidates = @()
$cmd = Get-Command mysqldump -ErrorAction SilentlyContinue
if ($cmd) { $dumpCandidates += $cmd.Source }
$dumpCandidates += @(
  "C:\xampp\mysql\bin\mysqldump.exe",
  "D:\xampp\mysql\bin\mysqldump.exe",
  "C:\laragon\bin\mysql\mysql-*\bin\mysqldump.exe",
  "D:\pos\local-runtime\mariadb-*\bin\mysqldump.exe",
  "C:\Program Files\MariaDB*\bin\mysqldump.exe",
  "C:\Program Files\MySQL\MySQL Server*\bin\mysqldump.exe"
)

$mysqldump = $null
foreach ($pattern in $dumpCandidates) {
  $found = Get-Item -Path $pattern -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($found) {
    $mysqldump = $found.FullName
    break
  }
}

if (-not $mysqldump) {
  Write-Host "[ERROR] ไม่พบ mysqldump.exe ในเครื่องนี้ (ตรวจสอบว่าติดตั้ง XAMPP หรือ MariaDB แล้ว)" -ForegroundColor Red
  exit 1
}

Write-Host "Using mysqldump : $mysqldump" -ForegroundColor Gray
Write-Host "Database        : $DbUser@${DbHost}:${DbPort}/$DbName" -ForegroundColor Gray

# 3. เตรียมโฟลเดอร์ปลายทาง
if ([string]::IsNullOrWhiteSpace($OutputDir)) {
  $OutputDir = Join-Path $PSScriptRoot "exports"
}
New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null

$timestamp = Get-Date -Format "yyyyMMdd_HHmmss"
$modeTag = if ($CatalogOnly) { "catalog" } else { "full" }
$outFile = Join-Path $OutputDir "${DbName}_${modeTag}_${timestamp}.sql"

# 4. สร้างอาร์กิวเมนต์ mysqldump
$argsList = @(
  "-h", $DbHost,
  "-P", "$DbPort",
  "-u", $DbUser,
  "--default-character-set=utf8mb4",
  "--single-transaction",
  "--quick",
  "--add-drop-table",
  "--set-gtid-purged=OFF",
  "--result-file=$outFile"
)
if (-not [string]::IsNullOrEmpty($DbPass)) {
  $argsList += "--password=$DbPass"
}

if ($CatalogOnly) {
  Write-Host "Mode            : Catalog Only (category, product, product_uom, out_of_stock, users, payment, metadata)" -ForegroundColor Yellow
  $argsList += @($DbName, "category", "product", "product_uom", "out_of_stock", "users", "payment", "metadata")
} else {
  Write-Host "Mode            : Full Database (ทุกตารางใน $DbName)" -ForegroundColor Yellow
  $argsList += @("--routines", "--triggers", $DbName)
}

Write-Host "`nExporting SQL..." -ForegroundColor Cyan

# MariaDB mysqldump ไม่มี flag --set-gtid-purged -> ลองรันและ fallback อัตโนมัติถ้าไม่รองรับ
$errFile = [System.IO.Path]::GetTempFileName()
try {
  $p = Start-Process -FilePath $mysqldump -ArgumentList $argsList -NoNewWindow -Wait -PassThru -RedirectStandardError $errFile
  if ($p.ExitCode -ne 0) {
    $errText = Get-Content $errFile -Raw -ErrorAction SilentlyContinue
    if ($errText -match 'set-gtid-purged') {
      $argsList = $argsList | Where-Object { $_ -ne '--set-gtid-purged=OFF' }
      $p = Start-Process -FilePath $mysqldump -ArgumentList $argsList -NoNewWindow -Wait -PassThru -RedirectStandardError $errFile
    }
  }
  if ($p.ExitCode -ne 0) {
    $errText = Get-Content $errFile -Raw -ErrorAction SilentlyContinue
    Write-Host "[ERROR] Export ไม่สำเร็จ:`n$errText" -ForegroundColor Red
    exit 1
  }
} finally {
  Remove-Item $errFile -Force -ErrorAction SilentlyContinue
}

$sizeKb = [Math]::Round((Get-Item $outFile).Length / 1KB, 1)
Write-Host "`n[SUCCESS] Export สำเร็จ!" -ForegroundColor Green
Write-Host "File : $outFile ($sizeKb KB)" -ForegroundColor Green
Write-Host "`nขั้นตอนถัดไป: ก๊อปไฟล์ .sql นี้มาวางที่เครื่อง TAR_POS แล้วลากใส่ไฟล์ 2-import-htdocs-db.bat" -ForegroundColor Cyan
