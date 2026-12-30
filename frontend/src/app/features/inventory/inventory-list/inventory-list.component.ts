import { Component, computed, inject, signal } from '@angular/core';
import { DatePipe, NgTemplateOutlet } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatDialog, MatDialogModule } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { AuthService } from '../../../core/services/auth.service';
import { ProductStoreService } from '../../../core/services/product-store.service';
import { getProductImageUrl } from '../../../core/utils/product-image.util';
import { StockMovementType } from '../../../models/inventory.model';
import { Product } from '../../../models/product.model';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { InventoryAdjustDialogComponent } from '../inventory-adjust-dialog/inventory-adjust-dialog.component';

const MOVEMENT_LABELS: Record<StockMovementType, string> = {
  RECEIVE: 'รับเข้า',
  ADJUST: 'ปรับปรุง',
  POS_MANUAL: 'ปรับจากหน้าขาย',
  SALE: 'ขาย',
  REFUND: 'คืนสินค้า',
};

@Component({
  selector: 'app-inventory-list',
  imports: [
    DatePipe,
    NgTemplateOutlet,
    FormsModule,
    PageHeaderComponent,
    MatIconModule,
    MatDialogModule,
  ],
  templateUrl: './inventory-list.component.html',
  styleUrl: './inventory-list.component.scss',
})
export class InventoryListComponent {
  private readonly store = inject(ProductStoreService);
  private readonly authService = inject(AuthService);
  private readonly dialog = inject(MatDialog);

  protected readonly view = signal<'stock' | 'history'>('stock');
  protected readonly searchQuery = signal('');
  /** ของหมดขึ้นก่อน ตามด้วยใกล้หมด ที่เหลือเรียงตามเดิม */
  protected readonly products = computed(() =>
    [...this.store.search(this.searchQuery())].sort((a, b) => this.urgency(a) - this.urgency(b)),
  );
  protected readonly imageOf = getProductImageUrl;
  protected readonly movements = this.store.movementList;
  protected readonly canAdjust = computed(() => this.authService.hasRole(['ADMIN', 'MANAGER']));

  constructor() {
    this.store.loadMovements();
  }

  movementLabel(type: StockMovementType): string {
    return MOVEMENT_LABELS[type] ?? type;
  }

  isLowStock(product: Product): boolean {
    return product.stock <= product.minStock;
  }

  openAdjust(product: Product): void {
    this.dialog.open(InventoryAdjustDialogComponent, {
      width: '420px',
      data: { product },
    });
  }

  private urgency(product: Product): number {
    if (product.stock <= 0) return 0;
    return this.isLowStock(product) ? 1 : 2;
  }
}
