import { Component, computed, inject, signal } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { AuthService } from '../../services/auth.service';
import { CategoryStoreService } from '../../services/category-store.service';
import { ProductStoreService } from '../../services/product-store.service';
import { SaleStoreService } from '../../services/sale-store.service';
import { NavItem } from '../../models/nav-item.model';
import { UserRole } from '../../../models/user.model';
import { BottomNavComponent } from '../bottom-nav/bottom-nav.component';
import { SidebarComponent } from '../sidebar/sidebar.component';

const ROLE_LABELS: Record<UserRole, string> = {
  ADMIN: 'ผู้ดูแลระบบ',
  MANAGER: 'ผู้จัดการ',
  CASHIER: 'แคชเชียร์',
};

@Component({
  selector: 'app-main-layout',
  imports: [RouterOutlet, SidebarComponent, BottomNavComponent],
  templateUrl: './main-layout.component.html',
  styleUrl: './main-layout.component.scss',
})
export class MainLayoutComponent {
  private readonly authService = inject(AuthService);
  private readonly categoryStore = inject(CategoryStoreService);
  private readonly productStore = inject(ProductStoreService);
  private readonly saleStore = inject(SaleStoreService);

  protected readonly sidebarCollapsed = signal(false);

  constructor() {
    this.categoryStore.loadCategories();
    this.productStore.loadProducts();
    this.productStore.loadMovements();
    this.saleStore.loadServerOrders();
  }

  protected readonly cashierName = computed(
    () => this.authService.currentUser()?.displayName ?? 'ผู้ใช้งาน',
  );

  protected readonly roleLabel = computed(() => {
    const role = this.authService.currentUser()?.role;
    if (!role) return '';
    const label = ROLE_LABELS[role];
    return this.cashierName().includes(label) ? '' : label;
  });

  protected readonly lowStockCount = computed(() => this.productStore.lowStockProducts().length);

  protected readonly navItems = computed<NavItem[]>(() => {
    const user = this.authService.currentUser();
    const all: NavItem[] = [
      { label: 'แดชบอร์ด', icon: 'dashboard', route: '/dashboard' },
      { label: 'สินค้า', icon: 'inventory_2', route: '/products' },
      { label: 'หมวดหมู่', icon: 'category', route: '/categories', roles: ['ADMIN', 'MANAGER'] },
      {
        label: 'สต็อก',
        icon: 'warehouse',
        route: '/inventory',
        roles: ['ADMIN', 'MANAGER'],
        badge: this.lowStockCount(),
      },
      { label: 'รายงานการขาย', icon: 'analytics', route: '/reports', roles: ['ADMIN', 'MANAGER'] },
    ];
    if (!user) return all;
    return all.filter((item) => !item.roles || item.roles.includes(user.role));
  });

  toggleSidebar(): void {
    this.sidebarCollapsed.update((v) => !v);
  }

  logout(): void {
    this.authService.logout();
  }
}
