import { Component, computed, inject, signal } from '@angular/core';
import { CurrencyPipe, DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatDividerModule } from '@angular/material/divider';
import { ShiftSummary } from '../../../../models/shift.model';
import { ShiftStoreService } from '../../../../core/services/shift-store.service';

export interface ShiftDialogData {
  mode: 'open' | 'close';
  shift?: ShiftSummary | null;
}

@Component({
  selector: 'app-shift-dialog',
  imports: [
    CurrencyPipe,
    DatePipe,
    FormsModule,
    MatDialogModule,
    MatButtonModule,
    MatIconModule,
    MatFormFieldModule,
    MatInputModule,
    MatDividerModule,
  ],
  templateUrl: './shift-dialog.component.html',
  styleUrl: './shift-dialog.component.scss',
})
export class ShiftDialogComponent {
  private readonly dialogRef = inject(MatDialogRef<ShiftDialogComponent>);
  private readonly shiftStore = inject(ShiftStoreService);
  readonly data = inject<ShiftDialogData>(MAT_DIALOG_DATA);

  protected readonly amount = signal<number>(
    this.data.mode === 'close' ? (this.data.shift?.expected ?? 0) : 0,
  );
  protected readonly submitting = signal(false);
  protected readonly errorMessage = signal<string | null>(null);
  protected readonly presets = [0, 500, 1000, 2000, 5000];

  protected readonly difference = computed(() => {
    if (this.data.mode !== 'close' || !this.data.shift) return 0;
    const counted = Number(this.amount()) || 0;
    return Math.round((counted - this.data.shift.expected) * 100) / 100;
  });

  setAmount(val: number): void {
    this.amount.set(val);
    this.errorMessage.set(null);
  }

  onAmountChange(val: string | number): void {
    const parsed = Number(val);
    this.amount.set(Number.isFinite(parsed) && parsed >= 0 ? parsed : 0);
    this.errorMessage.set(null);
  }

  submit(): void {
    const value = Number(this.amount());
    if (!Number.isFinite(value) || value < 0) {
      this.errorMessage.set('กรุณากรอกจำนวนเงินให้ถูกต้อง (>= 0)');
      return;
    }

    this.submitting.set(true);
    this.errorMessage.set(null);

    if (this.data.mode === 'open') {
      this.shiftStore.openShift(value).subscribe({
        next: (opened) => {
          this.submitting.set(false);
          this.dialogRef.close(opened);
        },
        error: (err) => {
          this.submitting.set(false);
          this.errorMessage.set(err?.error?.message || 'ไม่สามารถเปิดกะได้ กรุณาลองใหม่');
        },
      });
      return;
    }

    const shiftId = this.data.shift?.id;
    if (!shiftId) {
      this.submitting.set(false);
      this.errorMessage.set('ไม่พบข้อมูลกะที่เปิดอยู่');
      return;
    }

    this.shiftStore.closeShift(shiftId, value).subscribe({
      next: (closed) => {
        this.submitting.set(false);
        this.dialogRef.close(closed);
      },
      error: (err) => {
        this.submitting.set(false);
        this.errorMessage.set(err?.error?.message || 'ไม่สามารถปิดกะได้ กรุณาลองใหม่');
      },
    });
  }

  cancel(): void {
    this.dialogRef.close(null);
  }
}
