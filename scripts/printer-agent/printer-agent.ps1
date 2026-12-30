# โปรแกรมช่วยพิมพ์ TAR POS
# เปิดไว้ในคอมร้านที่เสียบ Xprinter XP-58 เพื่อให้หน้าเว็บบนคลาวด์สั่งพิมพ์และเปิดลิ้นชักได้
# รับคำสั่งเฉพาะจากเบราว์เซอร์ในเครื่องนี้ และเฉพาะเว็บใน $AllowedOrigins เท่านั้น
param(
    [int]$Port = 9110,
    [string[]]$AllowedOrigins = @(
        'https://tar-pos-frontend.onrender.com',
        'https://tar-pos.onrender.com'
    )
)

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$PrinterName = 'Xprinter XP-58 (USB ตรง)'
$PrinterPort = 'USB 0483:070B'
$Width = 384
$MaxHeight = 4096
$MaxBody = 1MB
$CooldownMs = 1500

Add-Type -TypeDefinition @'
using System;
using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;

public static class Xp58Usb {
  [DllImport("cfgmgr32.dll", CharSet = CharSet.Unicode)]
  static extern uint CM_Get_Device_Interface_ListW(ref Guid cls, string deviceId, char[] buffer, uint len, uint flags);
  [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
  static extern IntPtr CreateFileW(string name, uint access, uint share, IntPtr security, uint disposition, uint flags, IntPtr template);
  [DllImport("kernel32.dll", SetLastError = true)]
  static extern bool WriteFile(IntPtr handle, byte[] data, uint len, out uint written, IntPtr overlapped);
  [DllImport("kernel32.dll", SetLastError = true)]
  static extern bool CloseHandle(IntPtr handle);

  public static string Find() {
    Guid usbPrinter = new Guid("28d78fad-5a12-11d1-ae5b-0000f803a8c2");
    char[] buffer = new char[16384];
    if (CM_Get_Device_Interface_ListW(ref usbPrinter, null, buffer, (uint)buffer.Length, 0) != 0) return "";
    foreach (string path in new string(buffer).Split('\0')) {
      if (path.ToUpperInvariant().StartsWith(@"\\?\USB#VID_0483&PID_070B#")) return path;
    }
    return "";
  }

  public static void Send(string path, byte[] data) {
    IntPtr handle = CreateFileW(path, 0x40000000u, 3u, IntPtr.Zero, 3u, 0u, IntPtr.Zero);
    if (handle == new IntPtr(-1)) throw new Win32Exception(Marshal.GetLastWin32Error());
    try {
      uint written;
      if (!WriteFile(handle, data, (uint)data.Length, out written, IntPtr.Zero)) throw new Win32Exception(Marshal.GetLastWin32Error());
      if (written != data.Length) throw new IOException("Short USB write");
    } finally {
      CloseHandle(handle);
    }
  }
}
'@

function New-PrintJob($request) {
    $action = [string]$request.action
    if (@('receipt', 'drawer', 'both') -cnotcontains $action) { throw 'คำสั่งเครื่องพิมพ์ไม่ถูกต้อง' }

    $job = New-Object System.IO.MemoryStream
    $job.Write([byte[]](0x1B, 0x40), 0, 2)

    if ($action -ne 'drawer') {
        $stride = $Width / 8
        $height = [int]$request.height
        if ([int]$request.width -ne $Width -or $height -lt 1 -or $height -gt $MaxHeight) {
            throw 'ขนาดใบเสร็จไม่ถูกต้อง (รองรับเฉพาะกระดาษ 58 มม.)'
        }
        try { $pixels = [Convert]::FromBase64String([string]$request.pixels) }
        catch { throw 'รูปแบบข้อมูลภาพใบเสร็จไม่ถูกต้อง' }
        if ($pixels.Length -ne $stride * $height) { throw 'ข้อมูลภาพใบเสร็จไม่ครบ' }

        # GS v 0 ส่งภาพทีละ 128 แถว แล้วป้อนกระดาษและตัด
        for ($y = 0; $y -lt $height; $y += 128) {
            $rows = [Math]::Min(128, $height - $y)
            $job.Write([byte[]](0x1D, 0x76, 0x30, 0, $stride, 0, $rows, 0), 0, 8)
            $job.Write($pixels, $y * $stride, $rows * $stride)
        }
        $job.Write([byte[]](10, 10, 10, 10, 0x1D, 0x56, 1), 0, 7)
    }
    if ($action -ne 'receipt') {
        $job.Write([byte[]](0x1B, 0x70, 0x30, 0x3C, 0x78), 0, 5)
    }
    , $job.ToArray()
}

function Send-Json($context, [int]$status, $body) {
    $bytes = [System.Text.Encoding]::UTF8.GetBytes(($body | ConvertTo-Json -Compress))
    $context.Response.StatusCode = $status
    $context.Response.ContentType = 'application/json; charset=utf-8'
    $context.Response.OutputStream.Write($bytes, 0, $bytes.Length)
}

function Invoke-Request($context) {
    $request = $context.Request
    $response = $context.Response
    $origin = $request.Headers['Origin']

    if (-not $origin -or $AllowedOrigins -cnotcontains $origin) {
        Send-Json $context 403 @{ message = 'เว็บนี้ไม่ได้รับอนุญาตให้ใช้เครื่องพิมพ์' }
        return
    }
    $response.Headers['Access-Control-Allow-Origin'] = $origin
    $response.Headers['Vary'] = 'Origin'
    $response.Headers['Cache-Control'] = 'no-store'

    $route = '{0} {1}' -f $request.HttpMethod, $request.Url.AbsolutePath
    if ($request.HttpMethod -eq 'OPTIONS') {
        $response.Headers['Access-Control-Allow-Methods'] = 'GET, POST'
        $response.Headers['Access-Control-Allow-Headers'] = 'Content-Type'
        $response.Headers['Access-Control-Allow-Private-Network'] = 'true'
        $response.StatusCode = 204
    }
    elseif ($route -eq 'GET /printer/status') {
        Send-Json $context 200 @{
            connected = [bool][Xp58Usb]::Find(); name = $PrinterName; port = $PrinterPort
            paperWidth = $Width; direct = $true
        }
    }
    elseif ($route -eq 'POST /printer/print') {
        if ($request.ContentType -notlike 'application/json*' -or
            $request.ContentLength64 -lt 1 -or $request.ContentLength64 -gt $MaxBody) {
            Send-Json $context 400 @{ message = 'ข้อมูลงานพิมพ์ไม่ถูกต้อง' }
            return
        }
        $reader = New-Object System.IO.StreamReader($request.InputStream, [System.Text.Encoding]::UTF8)
        try { $payload = New-PrintJob ($reader.ReadToEnd() | ConvertFrom-Json) }
        catch { Send-Json $context 400 @{ message = $_.Exception.Message }; return }

        if ($script:clock.ElapsedMilliseconds -lt $script:nextJobAt) {
            Send-Json $context 409 @{ message = 'กรุณารอสักครู่ก่อนส่งคำสั่งพิมพ์ใหม่' }
            return
        }
        $usb = [Xp58Usb]::Find()
        if (-not $usb) {
            Send-Json $context 409 @{ message = "ไม่พบเครื่องพิมพ์ $PrinterName กรุณาตรวจสาย USB และเปิดเครื่อง" }
            return
        }
        try { [Xp58Usb]::Send($usb, $payload) }
        catch {
            Send-Json $context 409 @{ message = "ส่งงานไม่สำเร็จ กรุณาตรวจสาย USB และเครื่องพิมพ์ ($($_.Exception.Message))" }
            return
        }
        $script:nextJobAt = $script:clock.ElapsedMilliseconds + $CooldownMs
        Write-Host ('{0:HH:mm:ss} ส่งงานพิมพ์แล้ว ({1} ไบต์)' -f (Get-Date), $payload.Length)
        Send-Json $context 200 @{ success = $true; direct = $true; message = 'ส่งข้อมูลทาง USB แล้ว • ตรวจผลที่อุปกรณ์' }
    }
    else {
        Send-Json $context 404 @{ message = 'ไม่พบคำสั่งนี้' }
    }
}

$clock = [System.Diagnostics.Stopwatch]::StartNew()
$nextJobAt = 0
$listener = New-Object System.Net.HttpListener
$listener.Prefixes.Add("http://localhost:$Port/")
try { $listener.Start() }
catch {
    Write-Host "เปิดโปรแกรมไม่ได้ อาจเปิดค้างไว้อยู่แล้ว (พอร์ต $Port): $($_.Exception.Message)" -ForegroundColor Red
    exit 1
}

Write-Host 'โปรแกรมช่วยพิมพ์ TAR POS ทำงานแล้ว เปิดหน้าต่างนี้ไว้ตอนขาย' -ForegroundColor Green
if ([Xp58Usb]::Find()) { Write-Host "พบเครื่องพิมพ์ $PrinterName" }
else { Write-Host 'ยังไม่พบเครื่องพิมพ์ ตรวจสาย USB และเปิดเครื่องพิมพ์' -ForegroundColor Yellow }

try {
    while ($listener.IsListening) {
        $pending = $listener.BeginGetContext($null, $null)
        while (-not $pending.AsyncWaitHandle.WaitOne(500)) { }
        $context = $listener.EndGetContext($pending)
        try { Invoke-Request $context }
        catch { Write-Host "คำขอมีปัญหา: $($_.Exception.Message)" -ForegroundColor Yellow }
        finally { try { $context.Response.Close() } catch { } }
    }
}
finally { $listener.Close() }
