import { Component, computed, inject, signal } from '@angular/core';
import { CurrencyPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { PaymentMethod } from '../../../../models/shift.model';

export interface PaymentDialogData {
  total: number;
  itemCount: number;
}

export interface PaymentDialogResult {
  paymentMethod: PaymentMethod;
  receivedAmount: number;
  changeAmount: number;
}

interface QuickCashOption {
  amount: number;
  label: string;
  kind: 'coin' | 'note';
}

@Component({
  selector: 'app-payment-dialog',
  imports: [CurrencyPipe, FormsModule, MatDialogModule, MatButtonModule, MatIconModule],
  templateUrl: './payment-dialog.component.html',
  styleUrl: './payment-dialog.component.scss',
})
export class PaymentDialogComponent {
  private readonly dialogRef = inject(MatDialogRef<PaymentDialogComponent>);
  readonly data = inject<PaymentDialogData>(MAT_DIALOG_DATA);

  protected readonly paymentMethod = signal<PaymentMethod>('CASH');
  /** Raw numeric string edited by touch numpad / quick cash buttons / keyboard */
  protected readonly receivedInput = signal<string>('');

  /** Exact 3x3 Thai coin & banknote quick-add grid modeled after QuickPOS (htdocs) */
  protected readonly quickCashOptions: QuickCashOption[] = [
    { amount: 1, label: '฿1', kind: 'coin' },
    { amount: 2, label: '฿2', kind: 'coin' },
    { amount: 5, label: '฿5', kind: 'coin' },
    { amount: 10, label: '฿10', kind: 'coin' },
    { amount: 20, label: '฿20', kind: 'note' },
    { amount: 50, label: '฿50', kind: 'note' },
    { amount: 100, label: '฿100', kind: 'note' },
    { amount: 500, label: '฿500', kind: 'note' },
    { amount: 1000, label: '฿1,000', kind: 'note' },
  ];

  protected readonly numpadKeys: readonly string[] = [
    '7',
    '8',
    '9',
    '4',
    '5',
    '6',
    '1',
    '2',
    '3',
    '0',
    '00',
    'DEL',
  ];

  protected readonly receivedAmount = computed<number>(() => {
    if (this.paymentMethod() === 'TRANSFER') {
      return Math.round(this.data.total * 100) / 100;
    }
    const parsed = Number(this.receivedInput());
    return Number.isFinite(parsed) && parsed >= 0 ? Math.round(parsed * 100) / 100 : 0;
  });

  protected readonly changeAmount = computed<number>(() => {
    if (this.paymentMethod() === 'TRANSFER') return 0;
    const diff = this.receivedAmount() - this.data.total;
    return Math.round(diff * 100) / 100;
  });

  protected readonly canConfirm = computed<boolean>(() => {
    if (this.paymentMethod() === 'TRANSFER') return true;
    return this.receivedAmount() >= this.data.total;
  });

  selectMethod(method: PaymentMethod): void {
    this.paymentMethod.set(method);
    if (method === 'TRANSFER') {
      this.receivedInput.set(String(Math.round(this.data.total * 100) / 100));
    }
  }

  /** Quick-add coin/banknote (accumulates like htdocs QuickPOS so cashier can tap 100 + 20 = 120) */
  addCash(amount: number): void {
    if (this.paymentMethod() !== 'CASH') {
      this.paymentMethod.set('CASH');
      this.receivedInput.set('');
    }
    const next = Math.round((this.receivedAmount() + amount) * 100) / 100;
    this.receivedInput.set(String(next));
  }

  setExact(): void {
    this.paymentMethod.set('CASH');
    const exact = Math.round(this.data.total * 100) / 100;
    this.receivedInput.set(String(exact));
  }

  clearCash(): void {
    this.receivedInput.set('');
  }

  pressNumpad(key: string): void {
    if (this.paymentMethod() !== 'CASH') {
      this.paymentMethod.set('CASH');
      this.receivedInput.set('');
    }
    const current = this.receivedInput();
    if (key === 'DEL') {
      this.receivedInput.set(current.slice(0, -1));
      return;
    }
    if (current.length >= 9) return;
    const next = (current === '0' ? '' : current) + key;
    if (next === '00') {
      this.receivedInput.set('0');
      return;
    }
    this.receivedInput.set(next);
  }

  onManualInput(value: string): void {
    const cleaned = value.replace(/[^0-9.]/g, '');
    const parts = cleaned.split('.');
    const normalized =
      parts.length > 2 ? `${parts[0]}.${parts.slice(1).join('').slice(0, 2)}` : cleaned;
    this.receivedInput.set(normalized);
  }

  confirm(): void {
    if (!this.canConfirm()) return;
    const method = this.paymentMethod();
    const received = this.receivedAmount();
    const change = method === 'TRANSFER' ? 0 : Math.max(0, this.changeAmount());

    const result: PaymentDialogResult = {
      paymentMethod: method,
      receivedAmount: received,
      changeAmount: change,
    };
    this.dialogRef.close(result);
  }

  cancel(): void {
    this.dialogRef.close(null);
  }
}
