import { CurrencyPipe, DecimalPipe } from '@angular/common';
import { Component, input } from '@angular/core';
import { DailySalesSummary } from '../../../models/sale.model';

/** แถบสรุปยอดขาย ใช้ในแดชบอร์ดและรายงาน */
@Component({
  selector: 'app-sales-figures',
  imports: [CurrencyPipe, DecimalPipe],
  templateUrl: './sales-figures.component.html',
  styleUrl: './sales-figures.component.scss',
})
export class SalesFiguresComponent {
  readonly label = input.required<string>();
  readonly summary = input.required<DailySalesSummary>();
  readonly showProfit = input(true);
}
