import { Component, OnInit, inject, signal } from '@angular/core';
import { CurrencyPipe, DatePipe } from '@angular/common';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatDividerModule } from '@angular/material/divider';
import { ReceiptData } from '../../../../models/receipt.model';
import { PrinterJobAction, PrinterService } from '../../../../core/services/printer.service';

@Component({
  selector: 'app-receipt-dialog',
  imports: [CurrencyPipe, DatePipe, MatDialogModule, MatButtonModule, MatIconModule, MatDividerModule],
  templateUrl: './receipt-dialog.component.html',
  styleUrl: './receipt-dialog.component.scss',
})
export class ReceiptDialogComponent implements OnInit {
  private readonly dialogRef = inject(MatDialogRef<ReceiptDialogComponent>);
  protected readonly printer = inject(PrinterService);
  readonly receipt = inject<ReceiptData>(MAT_DIALOG_DATA);

  protected readonly busy = signal(false);
  protected readonly usbStatus = signal<string | null>(null);
  protected readonly usbError = signal(false);

  ngOnInit(): void {
    this.printer.refreshStatus().subscribe((s) => {
      if (!s.connected) {
        this.usbError.set(true);
        this.usbStatus.set('ไม่พบ Xprinter XP-58 (USB 0483:070B) กรุณาตรวจสาย USB');
      } else {
        this.usbError.set(false);
        this.usbStatus.set(`พร้อมพิมพ์: ${s.name} • 58 มม.`);
      }
    });
  }

  sendToXp58(action: PrinterJobAction): void {
    if (this.busy()) return;
    this.busy.set(true);
    this.usbError.set(false);
    this.usbStatus.set('กำลังส่งข้อมูลทาง USB…');

    this.printer.sendJob(action, this.receipt).subscribe({
      next: (res) => {
        this.usbError.set(!res.success);
        this.usbStatus.set(res.message || 'ส่งข้อมูลทาง USB แล้ว • ตรวจผลที่อุปกรณ์');
        setTimeout(() => this.busy.set(false), 1500);
      },
      error: (err) => {
        this.usbError.set(true);
        this.usbStatus.set(err?.error?.message || 'ส่งงานไม่สำเร็จ กรุณาตรวจสาย USB และเปิดเครื่องพิมพ์');
        this.busy.set(false);
      },
    });
  }

  close(): void {
    this.dialogRef.close(true);
  }
}
