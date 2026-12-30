import { Injectable, InjectionToken, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, catchError, from, of, switchMap, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { ReceiptData } from '../../models/receipt.model';
import { PRINTER_AGENT_URL, resolvePrinterUrl } from '../utils/printer-url.util';

export type PrinterJobAction = 'receipt' | 'drawer' | 'both';

export interface PrinterStatus {
  connected: boolean;
  name: string;
  port: string;
  paperWidth: number;
  direct: boolean;
}

export interface PrintJobResult {
  success: boolean;
  direct: boolean;
  message: string;
}

interface BitmapPayload {
  width: number;
  height: number;
  pixels: string;
}

type CanvasRow = [string, string] | null;

const CHECK_CABLE = 'ไม่พบ Xprinter XP-58 กรุณาตรวจสาย USB และเปิดเครื่องพิมพ์';
const OPEN_AGENT =
  'ติดต่อโปรแกรมช่วยพิมพ์ในคอมเครื่องนี้ไม่ได้ เปิดไฟล์ start-printer-agent.bat แล้วค้นหาอีกครั้ง ถ้าเบราว์เซอร์ถามให้กดอนุญาต';

const XP58_WIDTH = 384; // 58mm (48 bytes per row)

export const PRINTER_BASE_URL = new InjectionToken<string>('PRINTER_BASE_URL', {
  providedIn: 'root',
  factory: () => resolvePrinterUrl(globalThis.location?.hostname ?? '', environment.apiUrl),
});

@Injectable({ providedIn: 'root' })
export class PrinterService {
  private readonly http = inject(HttpClient, { optional: true });
  private readonly baseUrl = inject(PRINTER_BASE_URL);

  readonly status = signal<PrinterStatus>({
    connected: false,
    name: 'Xprinter XP-58 (USB ตรง)',
    port: 'USB 0483:070B',
    paperWidth: XP58_WIDTH,
    direct: true,
  });

  readonly checking = signal(false);
  /** บอกพนักงานว่าต้องทำอะไรเมื่อใช้เครื่องพิมพ์ไม่ได้ */
  readonly problem = signal('');

  refreshStatus(): Observable<PrinterStatus> {
    if (!this.http) {
      return of(this.status());
    }
    this.checking.set(true);
    return this.http.get<PrinterStatus>(`${this.baseUrl}/printer/status`).pipe(
      tap((s) => {
        this.status.set(s);
        this.problem.set(s.connected ? '' : CHECK_CABLE);
        this.checking.set(false);
      }),
      catchError(() => {
        this.status.update((curr) => ({ ...curr, connected: false }));
        this.problem.set(this.baseUrl === PRINTER_AGENT_URL ? OPEN_AGENT : CHECK_CABLE);
        this.checking.set(false);
        return of(this.status());
      }),
    );
  }

  sendJob(action: PrinterJobAction, receipt?: ReceiptData): Observable<PrintJobResult> {
    if (!this.http) {
      return of({ success: false, direct: true, message: 'ไม่พบการเชื่อมต่อ Backend API' });
    }

    if (action === 'drawer') {
      return this.http.post<PrintJobResult>(`${this.baseUrl}/printer/print`, { action });
    }

    const bitmapPromise = receipt ? this.renderReceiptBitmap(receipt) : this.renderTestBitmap();
    return from(bitmapPromise).pipe(
      switchMap((bitmap) =>
        this.http!.post<PrintJobResult>(`${this.baseUrl}/printer/print`, {
          action,
          width: bitmap.width,
          height: bitmap.height,
          pixels: bitmap.pixels,
        }),
      ),
    );
  }

  async renderTestBitmap(): Promise<BitmapPayload> {
    const now = new Date().toLocaleString('th-TH', {
      day: '2-digit',
      month: '2-digit',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    });
    const rows: CanvasRow[] = [
      ['TAR POS', 'center'],
      ['บิลทดสอบเครื่องพิมพ์', 'center'],
      [now, 'center'],
      null,
      ['ทดสอบภาษาไทย × 1', '0.00'],
      null,
      ['รวม (บาท)', '0.00'],
      ['Xprinter XP-58 • 58 มม.', 'center'],
    ];
    return this.rowsToBitmap(rows);
  }

  async renderReceiptBitmap(receipt: ReceiptData): Promise<BitmapPayload> {
    const date = new Date(receipt.createdAt).toLocaleString('th-TH', {
      day: '2-digit',
      month: '2-digit',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    });
    const fmt = (n: number) =>
      n.toLocaleString('th-TH', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

    const rows: CanvasRow[] = [
      ['TAR POS', 'center'],
      ['ใบเสร็จรับเงิน / Receipt', 'center'],
      [`เลขที่ ${receipt.receiptNo}`, 'center'],
      [date, 'center'],
      [`พนักงาน: ${receipt.cashierName}`, 'center'],
      null,
    ];

    for (const item of receipt.items) {
      const lineTotal = item.product.price * item.quantity;
      rows.push([`${item.product.name} × ${item.quantity}`, fmt(lineTotal)]);
    }

    rows.push(null);
    rows.push([`รวม (${receipt.summary.itemCount} ชิ้น)`, fmt(receipt.summary.subtotal)]);
    if (receipt.summary.discount > 0) {
      rows.push(['ส่วนลด', `-${fmt(receipt.summary.discount)}`]);
    }
    if (receipt.summary.tax > 0) {
      rows.push(['ภาษี', fmt(receipt.summary.tax)]);
    }
    rows.push(['ยอดสุทธิ (บาท)', fmt(receipt.summary.total)]);

    if (receipt.paymentMethod) {
      rows.push([
        'ชำระโดย',
        receipt.paymentMethod === 'TRANSFER' ? 'โอนเงิน/พร้อมเพย์' : 'เงินสด',
      ]);
    }
    if (receipt.receivedAmount != null) {
      rows.push(['รับเงิน', fmt(receipt.receivedAmount)]);
    }
    if (receipt.changeAmount != null) {
      rows.push(['เงินทอน', fmt(receipt.changeAmount)]);
    }

    rows.push(null);
    rows.push(['ขอบคุณที่ใช้บริการ', 'center']);

    return this.rowsToBitmap(rows);
  }

  private async rowsToBitmap(rows: CanvasRow[]): Promise<BitmapPayload> {
    const width = XP58_WIDTH;
    const fontSize = 22;
    const lineHeight = Math.ceil(fontSize * 1.65);
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = (rows.length + 1) * lineHeight;

    const ctx = canvas.getContext('2d');
    if (!ctx) {
      throw new Error('ไม่สามารถสร้าง Canvas สำหรับพิมพ์ใบเสร็จได้');
    }

    if (typeof document !== 'undefined' && document.fonts) {
      try {
        await document.fonts.load(`${fontSize}px Sarabun`, 'บิลทดสอบภาษาไทย TAR POS');
      } catch {
        // fallback to system Thai font
      }
    }

    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, width, canvas.height);

    ctx.fillStyle = '#000000';
    ctx.font = `${fontSize}px Sarabun, Kanit, Tahoma, sans-serif`;
    ctx.textBaseline = 'middle';

    rows.forEach((row, index) => {
      const y = lineHeight * (index + 1);
      if (!row) {
        ctx.fillRect(10, y, width - 20, 2);
        return;
      }
      const [label, value] = row;
      if (value === 'center') {
        ctx.textAlign = 'center';
        ctx.fillText(label, width / 2, y, width - 20);
        return;
      }
      ctx.textAlign = 'left';
      ctx.fillText(label, 10, y, width * 0.67);
      ctx.textAlign = 'right';
      ctx.fillText(value, width - 10, y, width * 0.28);
    });

    const rgba = ctx.getImageData(0, 0, width, canvas.height).data;
    let binary = '';
    for (let i = 0; i < rgba.length; i += 32) {
      let byte = 0;
      for (let bit = 0; bit < 8; bit++) {
        if (rgba[i + bit * 4] < 150) {
          byte |= 128 >> bit;
        }
      }
      binary += String.fromCharCode(byte);
    }

    return {
      width,
      height: canvas.height,
      pixels: btoa(binary),
    };
  }
}
