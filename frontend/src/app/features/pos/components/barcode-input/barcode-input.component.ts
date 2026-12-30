import { Component, ElementRef, output, signal, viewChild } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';

@Component({
  selector: 'app-barcode-input',
  imports: [MatIconModule],
  templateUrl: './barcode-input.component.html',
  styleUrl: './barcode-input.component.scss',
})
export class BarcodeInputComponent {
  /** กด Enter หรือสแกนเสร็จ หน้าที่รับไปใช้เป็นคนสั่ง clear() เอง */
  readonly scan = output<string>();
  /** ข้อความที่กำลังพิมพ์ ใช้กรองรายการสินค้า */
  readonly query = output<string>();

  private readonly inputRef = viewChild<ElementRef<HTMLInputElement>>('barcodeInput');
  protected readonly hasValue = signal(false);

  focus(): void {
    const element = this.inputRef()?.nativeElement;
    if (element) {
      element.focus();
      element.select();
    }
  }

  onInput(event: Event): void {
    this.update((event.target as HTMLInputElement).value);
  }

  clear(): void {
    const el = this.inputRef()?.nativeElement;
    if (el) {
      el.value = '';
      this.update('');
    }
  }

  submit(): void {
    const value = this.inputRef()?.nativeElement.value.trim();
    if (value) {
      this.scan.emit(value);
    }
  }

  onKeydown(event: KeyboardEvent): void {
    if (event.key === 'Enter') {
      event.preventDefault();
      this.submit();
    } else if (event.key === 'Escape') {
      this.clear();
    }
  }

  private update(value: string): void {
    this.hasValue.set(value.trim().length > 0);
    this.query.emit(value);
  }
}
