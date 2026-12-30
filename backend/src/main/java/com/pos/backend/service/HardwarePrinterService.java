package com.pos.backend.service;

import com.pos.backend.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Direct Windows USB ESC/POS driver strictly for Xprinter XP-58 (USB VID_0483 & PID_070B)
 * and its RJ11-connected cash drawer.
 */
@Service
@Slf4j
public class HardwarePrinterService {

    public static final String PRINTER_NAME = "Xprinter XP-58 (USB ตรง)";
    public static final String PRINTER_PORT = "USB 0483:070B";
    public static final int PAPER_WIDTH = 384; // 58mm (48 bytes per row)
    private static final int MAX_HEIGHT = 4096;
    private static final long COOLDOWN_MS = 1500L;
    private static final Set<String> VALID_ACTIONS = Set.of("receipt", "drawer", "both");

    private final Object lock = new Object();
    private long lastJobAtMs = 0L;

    public record PrinterStatus(
            boolean connected,
            String name,
            String port,
            int paperWidth,
            boolean direct
    ) {
    }

    public record PrintResult(
            boolean success,
            boolean direct,
            String message
    ) {
    }

    public PrinterStatus status() {
        String usbPath = findXp58UsbPath();
        return new PrinterStatus(
                usbPath != null && !usbPath.isBlank(),
                PRINTER_NAME,
                PRINTER_PORT,
                PAPER_WIDTH,
                true
        );
    }

    public PrintResult print(String action, Integer width, Integer height, String pixelsBase64) {
        byte[] payload = buildEscPosPayload(action, width, height, pixelsBase64);
        synchronized (lock) {
            long now = System.currentTimeMillis();
            if (now - lastJobAtMs < COOLDOWN_MS) {
                throw new BusinessException("กรุณารอสักครู่ก่อนส่งคำสั่งพิมพ์ใหม่");
            }
            String usbPath = findXp58UsbPath();
            if (usbPath == null || usbPath.isBlank()) {
                throw new BusinessException("ไม่พบเครื่องพิมพ์ " + PRINTER_NAME + " กรุณาตรวจสาย USB และเปิดเครื่อง");
            }
            writeDirectUsb(usbPath, payload);
            lastJobAtMs = System.currentTimeMillis();
            log.info("Sent {} bytes to {} (action={})", payload.length, PRINTER_PORT, action);
            return new PrintResult(true, true, "ส่งข้อมูลทาง USB แล้ว • ตรวจผลที่อุปกรณ์");
        }
    }

    /**
     * Builds the ESC/POS byte stream for Xprinter XP-58 (384 dots / 58mm) and cash drawer pulse.
     */
    public byte[] buildEscPosPayload(String action, Integer width, Integer height, String pixelsBase64) {
        if (action == null || !VALID_ACTIONS.contains(action)) {
            throw new BusinessException("คำสั่งเครื่องพิมพ์ไม่ถูกต้อง (ต้องเป็น receipt, drawer หรือ both)");
        }

        ByteArrayOutputStream job = new ByteArrayOutputStream();
        // ESC @ (Initialize printer)
        job.write(0x1B);
        job.write(0x40);

        if (!"drawer".equals(action)) {
            int w = width != null ? width : PAPER_WIDTH;
            if (w != PAPER_WIDTH) {
                throw new BusinessException("เครื่องพิมพ์ Xprinter XP-58 รองรับเฉพาะกระดาษ 58 มม. (384 จุด)");
            }
            if (height == null || height < 1 || height > MAX_HEIGHT) {
                throw new BusinessException("ความสูงของใบเสร็จไม่ถูกต้อง");
            }
            if (pixelsBase64 == null || pixelsBase64.isBlank()) {
                throw new BusinessException("ไม่พบข้อมูลภาพใบเสร็จสำหรับพิมพ์");
            }

            byte[] pixels;
            try {
                pixels = Base64.getDecoder().decode(pixelsBase64);
            } catch (IllegalArgumentException e) {
                throw new BusinessException("รูปแบบข้อมูลภาพใบเสร็จไม่ถูกต้อง");
            }

            int stride = w / 8; // 48 bytes
            if (pixels.length != stride * height) {
                throw new BusinessException("ขนาดข้อมูลภาพใบเสร็จไม่ตรงกับความกว้าง 58 มม.");
            }

            // GS v 0 m xL xH yL yH d1...dk (128 rows per chunk)
            for (int y = 0; y < height; y += 128) {
                int rows = Math.min(128, height - y);
                job.write(0x1D);
                job.write('v');
                job.write('0');
                job.write(0x00);
                job.write(stride & 0xFF);
                job.write((stride >> 8) & 0xFF);
                job.write(rows & 0xFF);
                job.write((rows >> 8) & 0xFF);
                job.write(pixels, y * stride, rows * stride);
            }

            // Feed 4 lines + GS V 1 (partial cut / feed)
            job.write('\n');
            job.write('\n');
            job.write('\n');
            job.write('\n');
            job.write(0x1D);
            job.write('V');
            job.write(0x01);
        }

        if (!"receipt".equals(action)) {
            // ESC p 0 60 120 (Pin 0, 120ms ON, 240ms OFF)
            job.write(0x1B);
            job.write('p');
            job.write('0');
            job.write(0x3C);
            job.write(0x78);
        }

        return job.toByteArray();
    }

    private String findXp58UsbPath() {
        if (!isWindows()) {
            return null;
        }
        String script = """
                Add-Type -TypeDefinition @"
                using System;
                using System.Runtime.InteropServices;
                public class Xp58UsbFinder {
                  [DllImport("cfgmgr32.dll", CharSet = CharSet.Unicode)]
                  public static extern uint CM_Get_Device_Interface_ListW(ref Guid interfaceClassGuid, string pDeviceID, char[] buffer, uint bufferLen, uint ulFlags);
                  public static string Find() {
                    Guid g = new Guid("28d78fad-5a12-11d1-ae5b-0000f803a8c2");
                    char[] buf = new char[16384];
                    if (CM_Get_Device_Interface_ListW(ref g, null, buf, (uint)buf.Length, 0) != 0) return "";
                    string all = new string(buf);
                    string found = null;
                    foreach (var s in all.Split('\\0')) {
                      if (s.ToUpperInvariant().StartsWith(@"\\\\?\\USB#VID_0483&PID_070B#")) {
                        if (found != null) return "";
                        found = s;
                      }
                    }
                    return found ?? "";
                  }
                }
                "@
                [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
                Write-Output ([Xp58UsbFinder]::Find())
                """;
        try {
            String output = runPowerShell(script, null, null);
            return output.isBlank() ? null : output.trim();
        } catch (Exception e) {
            log.warn("Failed to scan Windows USB printer interfaces: {}", e.getMessage());
            return null;
        }
    }

    private void writeDirectUsb(String usbPath, byte[] payload) {
        if (!isWindows()) {
            throw new BusinessException("การพิมพ์ผ่าน USB ตรงรองรับเฉพาะระบบปฏิบัติการ Windows");
        }
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("xp58-job-", ".bin");
            Files.write(tempFile, payload);

            String script = """
                    param([string]$UsbPath, [string]$PayloadFile)
                    Add-Type -TypeDefinition @"
                    using System;
                    using System.IO;
                    using System.Runtime.InteropServices;
                    public class Xp58UsbWriter {
                      [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
                      public static extern IntPtr CreateFileW(string lpFileName, uint dwDesiredAccess, uint dwShareMode, IntPtr lpSecurityAttributes, uint dwCreationDisposition, uint dwFlagsAndAttributes, IntPtr hTemplateFile);
                      [DllImport("kernel32.dll", SetLastError = true)]
                      public static extern bool WriteFile(IntPtr hFile, byte[] lpBuffer, uint nNumberOfBytesToWrite, out uint lpNumberOfBytesWritten, IntPtr lpOverlapped);
                      [DllImport("kernel32.dll", SetLastError = true)]
                      public static extern bool CloseHandle(IntPtr hObject);
                      public static void Send(string path, byte[] data) {
                        IntPtr handle = CreateFileW(path, 0x40000000u, 3u, IntPtr.Zero, 3u, 0u, IntPtr.Zero);
                        if (handle == new IntPtr(-1)) {
                          throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error());
                        }
                        try {
                          uint written = 0;
                          if (!WriteFile(handle, data, (uint)data.Length, out written, IntPtr.Zero)) {
                            throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error());
                          }
                          if (written != (uint)data.Length) {
                            throw new IOException("Short USB write");
                          }
                        } finally {
                          CloseHandle(handle);
                        }
                      }
                    }
                    "@
                    $bytes = [System.IO.File]::ReadAllBytes($PayloadFile)
                    [Xp58UsbWriter]::Send($UsbPath, $bytes)
                    Write-Output "OK"
                    """;
            String result = runPowerShell(script, usbPath, tempFile.toAbsolutePath().toString());
            if (!result.trim().endsWith("OK")) {
                throw new BusinessException("ส่งงานพิมพ์ไม่สำเร็จ: " + result);
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("USB write to XP-58 failed", e);
            throw new BusinessException("ส่งงานไม่สำเร็จ กรุณาตรวจสาย USB และสถานะเครื่องพิมพ์ (" + e.getMessage() + ")");
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private String runPowerShell(String scriptContent, String arg1, String arg2) throws IOException, InterruptedException {
        Path psFile = Files.createTempFile("xp58-ps-", ".ps1");
        try {
            Files.writeString(psFile, scriptContent, StandardCharsets.UTF_8);
            ProcessBuilder pb = arg1 != null
                    ? new ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                    psFile.toAbsolutePath().toString(), arg1, arg2)
                    : new ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                    psFile.toAbsolutePath().toString());
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            String output = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!proc.waitFor(10, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                throw new IOException("PowerShell USB timeout");
            }
            if (proc.exitValue() != 0) {
                throw new IOException(output.trim());
            }
            return output;
        } finally {
            try {
                Files.deleteIfExists(psFile);
            } catch (IOException ignored) {
            }
        }
    }

    private boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }
}
