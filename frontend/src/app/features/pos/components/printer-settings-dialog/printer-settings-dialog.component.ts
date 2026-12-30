import { Component, OnInit, inject, signal } from '@angular/core';
import { MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatDividerModule } from '@angular/material/divider';
import { PrinterJobAction, PrinterService } from '../../../../core/services/printer.service';

@Component({
  selector: 'app-printer-settings-dialog',
  imports: [MatDialogModule, MatButtonModule, MatIconModule, MatDividerModule],
  templateUrl: './printer-settings-dialog.component.html',
  styleUrl: './printer-settings-dialog.component.scss',
})
export class PrinterSettingsDialogComponent implements OnInit {
  private readonly dialogRef = inject(MatDialogRef<PrinterSettingsDialogComponent>);
  protected readonly printer = inject(PrinterService);

  protected readonly busy = signal(false);
  protected readonly statusText = signal('กำลังตรวจสอบเครื่องพิมพ์…');
  protected readonly statusError = signal(false);

  ngOnInit(): void {
    this.scan();
  }

  scan(): void {
    this.busy.set(true);
    this.statusError.set(false);
    this.statusText.set('กำลังตรวจสอบเครื่องพิมพ์…');

    this.printer.refreshStatus().subscribe((s) => {
      this.busy.set(false);
      if (s.connected) {
        this.statusError.set(false);
        this.statusText.set('พบช่อง USB • เลือกโปรไฟล์ Xprinter XP-58 (58 มม.) พร้อมใช้งานแล้ว');
      } else {
        this.statusError.set(true);
        this.statusText.set('ไม่พบ Xprinter XP-58 (USB 0483:070B) กรุณาตรวจสาย USB และเปิดเครื่องแล้วกด "ค้นหาอีกครั้ง"');
      }
    });
  }

  runJob(action: PrinterJobAction): void {
    if (this.busy() || !this.printer.status().connected) return;
    this.busy.set(true);
    this.statusError.set(false);
    this.statusText.set('กำลังส่งคำสั่งทาง USB…');

    this.printer.sendJob(action).subscribe({
      next: (res) => {
        this.statusError.set(!res.success);
        this.statusText.set(res.message || 'ส่งข้อมูลทาง USB แล้ว • ตรวจผลที่อุปกรณ์');
        setTimeout(() => this.busy.set(false), 1500);
      },
      error: (err) => {
        this.statusError.set(true);
        this.statusText.set(err?.error?.message || 'ส่งงานไม่สำเร็จ กรุณาตรวจสาย USB และเครื่องพิมพ์');
        this.busy.set(false);
      },
    });
  }

  close(): void {
    this.dialogRef.close();
  }
}
