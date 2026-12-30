import { Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CurrencyPipe } from '@angular/common';
import { MatIconModule } from '@angular/material/icon';
import { MatDialog } from '@angular/material/dialog';
import { ProductStoreService } from '../../../core/services/product-store.service';
import { SaleStoreService } from '../../../core/services/sale-store.service';
import { AuthService } from '../../../core/services/auth.service';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { SalesFiguresComponent } from '../../../shared/components/sales-figures/sales-figures.component';
import { getProductImageUrl } from '../../../core/utils/product-image.util';
import { Product } from '../../../models/product.model';
import { InventoryAdjustDialogComponent } from '../../inventory/inventory-adjust-dialog/inventory-adjust-dialog.component';

@Component({
  selector: 'app-dashboard',
  imports: [PageHeaderComponent, SalesFiguresComponent, MatIconModule, RouterLink, CurrencyPipe],
  templateUrl: './dashboard.component.html',
  styleUrl: './dashboard.component.scss',
})
export class DashboardComponent {
  private readonly productStore = inject(ProductStoreService);
  private readonly saleStore = inject(SaleStoreService);
  private readonly authService = inject(AuthService);

  private readonly dialog = inject(MatDialog);

  protected readonly lowStock = this.productStore.lowStockProducts;
  /** หมดแล้วขึ้นก่อน และแสดงเท่าที่ดูจบในหน้าเดียว */
  protected readonly restockList = computed(() =>
    [...this.lowStock()].sort((a, b) => a.stock - b.stock).slice(0, 5),
  );
  protected readonly imageOf = getProductImageUrl;

  protected readonly isManagerOrAdmin = computed(() => {
    const role = this.authService.currentUser()?.role;
    return role === 'ADMIN' || role === 'MANAGER';
  });

  protected readonly todaySummary = this.saleStore.todaySummary;

  protected readonly topSellingProducts = computed(() => {
    return this.todaySummary().products.slice(0, 5);
  });

  openRestock(product: Product): void {
    this.dialog.open(InventoryAdjustDialogComponent, { width: '420px', data: { product } });
  }
}
