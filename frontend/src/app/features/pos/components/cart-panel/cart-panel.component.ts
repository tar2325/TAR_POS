import { Component, input, output, signal } from '@angular/core';
import { CurrencyPipe } from '@angular/common';
import { MatIconModule } from '@angular/material/icon';
import { CartItem, CartSummary } from '../../../../models/cart-item.model';

@Component({
  selector: 'app-cart-panel',
  imports: [CurrencyPipe, MatIconModule],
  templateUrl: './cart-panel.component.html',
  styleUrl: './cart-panel.component.scss',
})
export class CartPanelComponent {
  readonly items = input<CartItem[]>([]);
  readonly summary = input.required<CartSummary>();
  readonly increase = output<number>();
  readonly decrease = output<number>();
  readonly remove = output<number>();
  readonly checkout = output<void>();
  readonly clear = output<void>();

  /** เปิดดูรายการบนจอเล็ก (จอใหญ่แสดงรายการตลอด) */
  protected readonly open = signal(false);
}
