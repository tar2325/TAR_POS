import { Component, OnInit, inject, signal } from '@angular/core';
import { CurrencyPipe, DatePipe } from '@angular/common';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatDividerModule } from '@angular/material/divider';
import { MatSnackBar, MatSnackBarModule } from '@angular/material/snack-bar';
import { SaleOrder } from '../../../../models/sale.model';
import { ShiftSummary } from '../../../../models/shift.model';
import { SaleStoreService } from '../../../../core/services/sale-store.service';
import { ReceiptDialogComponent } from '../receipt-dialog/receipt-dialog.component';
import { ReceiptData } from '../../../../models/receipt.model';

export interface ShiftBillsDialogData {
  shift: ShiftSummary;
  cashierName: string;
}

@Component({
  selector: 'app-shift-bills-dialog',
  imports: [
    CurrencyPipe,
    DatePipe,
    MatDialogModule,
    MatButtonModule,
    MatIconModule,
    MatDividerModule,
    MatSnackBarModule,
  ],
  templateUrl: './shift-bills-dialog.component.html',
  styleUrl: './shift-bills-dialog.component.scss',
})
export class ShiftBillsDialogComponent implements OnInit {
  private readonly dialogRef = inject(MatDialogRef<ShiftBillsDialogComponent>);
  private readonly dialog = inject(MatDialog);
  private readonly snackBar = inject(MatSnackBar);
  private readonly saleStore = inject(SaleStoreService);
  readonly data = inject<ShiftBillsDialogData>(MAT_DIALOG_DATA);

  protected readonly orders = signal<SaleOrder[]>([]);
  protected readonly loading = signal(true);
  protected readonly refundingReceipt = signal<string | null>(null);

  ngOnInit(): void {
    this.loadBills();
  }

  loadBills(): void {
    this.loading.set(true);
    this.saleStore.loadShiftOrders(this.data.shift.id).subscribe({
      next: (list) => {
        this.orders.set(list);
        this.loading.set(false);
      },
      error: () => {
        this.loading.set(false);
      },
    });
  }

  reprint(order: SaleOrder): void {
    const receipt: ReceiptData = {
      receiptNo: order.receiptNo,
      createdAt: new Date(order.createdAt),
      cashierName: order.cashierName,
      shiftId: order.shiftId,
      paymentMethod: order.paymentMethod === 'TRANSFER' ? 'TRANSFER' : 'CASH',
      receivedAmount: order.receivedAmount,
      changeAmount: order.changeAmount,
      items: order.items.map((it) => ({
        product: {
          id: it.productId,
          sku: it.sku,
          barcode: it.barcode,
          name: it.productName,
          price: it.price,
          costPrice: it.costPrice,
          categoryId: 0,
          stock: 0,
          minStock: 0,
          active: true,
        },
        quantity: it.quantity,
      })),
      summary: {
        subtotal: order.subtotal,
        discount: order.discount,
        tax: order.tax,
        total: order.total,
        itemCount: order.itemCount,
      },
    };

    this.dialog.open(ReceiptDialogComponent, {
      width: '480px',
      maxWidth: '95vw',
      panelClass: 'receipt-dialog-panel',
      data: receipt,
    });
  }

  refund(order: SaleOrder): void {
    if (order.refunded || this.refundingReceipt()) return;
    if (typeof window !== 'undefined' && !window.confirm(`ยืนยันคืนบิล ${order.receiptNo} และคืนสต็อกสินค้า?`)) {
      return;
    }

    this.refundingReceipt.set(order.receiptNo);
    this.saleStore.refundSale(order.receiptNo, this.data.shift.id, this.data.cashierName).subscribe({
      next: (updated) => {
        this.orders.update((list) =>
          list.map((o) => (o.receiptNo === updated.receiptNo ? updated : o)),
        );
        this.refundingReceipt.set(null);
        this.snackBar.open(`คืนบิล ${order.receiptNo} และคืนสต็อกสำเร็จ`, 'ปิด', {
          duration: 3000,
          horizontalPosition: 'center',
          verticalPosition: 'top',
        });
      },
      error: (err) => {
        this.refundingReceipt.set(null);
        this.snackBar.open(err?.error?.message || 'ไม่สามารถคืนบิลได้', 'ปิด', {
          duration: 3500,
          horizontalPosition: 'center',
          verticalPosition: 'top',
        });
      },
    });
  }

  close(): void {
    this.dialogRef.close();
  }
}
