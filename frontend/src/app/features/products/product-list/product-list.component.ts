import {
  Component,
  computed,
  ElementRef,
  HostListener,
  inject,
  OnDestroy,
  OnInit,
  signal,
  viewChild,
} from '@angular/core';
import { CurrencyPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatSnackBar, MatSnackBarModule } from '@angular/material/snack-bar';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { MatTooltipModule } from '@angular/material/tooltip';
import { Subscription } from 'rxjs';
import { ProductStoreService } from '../../../core/services/product-store.service';
import { CategoryStoreService } from '../../../core/services/category-store.service';
import { getProductImageUrl } from '../../../core/utils/product-image.util';
import { Product, ProductPage } from '../../../models/product.model';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { LoadingComponent } from '../../../shared/components/loading/loading.component';
import { EmptyStateComponent } from '../../../shared/components/empty-state/empty-state.component';
import { AuthService } from '../../../core/services/auth.service';
import { ProductBulkImportDialogComponent } from '../components/product-bulk-import-dialog/product-bulk-import-dialog.component';
import {
  ProductQuickScanDialogComponent,
  QuickScanDialogResult,
} from '../components/product-quick-scan-dialog/product-quick-scan-dialog.component';

@Component({
  selector: 'app-product-list',
  imports: [
    CurrencyPipe,
    FormsModule,
    RouterLink,
    PageHeaderComponent,
    LoadingComponent,
    EmptyStateComponent,
    MatIconModule,
    MatSnackBarModule,
    MatSlideToggleModule,
    MatTooltipModule,
  ],
  templateUrl: './product-list.component.html',
  styleUrl: './product-list.component.scss',
})
export class ProductListComponent implements OnInit, OnDestroy {
  private readonly store = inject(ProductStoreService);
  private readonly categoryStore = inject(CategoryStoreService);
  private readonly authService = inject(AuthService);
  private readonly dialog = inject(MatDialog);
  private readonly snackBar = inject(MatSnackBar);

  private readonly scannerInputRef = viewChild<ElementRef<HTMLInputElement>>('scannerInput');

  protected readonly loading = signal(true);
  protected readonly searchQuery = signal('');
  protected readonly selectedCategoryId = signal<number | null>(null);
  protected readonly pageIndex = signal(0);
  protected readonly pageSize = signal(25);
  protected readonly pageSizeOptions = [25, 50, 100];
  protected readonly scanBarcodeInput = signal('');
  protected readonly fastRestockMode = signal(false);

  private readonly pageData = signal<ProductPage | null>(null);
  private searchTimer: ReturnType<typeof setTimeout> | null = null;
  private pageSub: Subscription | null = null;

  protected readonly canEdit = computed(() => this.authService.hasRole(['ADMIN', 'MANAGER']));
  protected readonly categories = this.categoryStore.categoryList;

  private readonly localPage = computed<ProductPage>(() =>
    this.store.sliceLocalPage({
      page: this.pageIndex(),
      size: this.pageSize(),
      q: this.searchQuery(),
      categoryId: this.selectedCategoryId(),
    }),
  );

  private readonly activePage = computed<ProductPage>(() => this.pageData() ?? this.localPage());

  protected readonly products = computed(() => this.activePage().content);
  protected readonly totalElements = computed(() => this.activePage().totalElements);
  protected readonly totalPages = computed(() => Math.max(1, this.activePage().totalPages));
  protected readonly isFirstPage = computed(() => this.pageIndex() <= 0);
  protected readonly isLastPage = computed(
    () => this.totalElements() === 0 || this.pageIndex() >= this.totalPages() - 1,
  );
  protected readonly rangeStart = computed(() =>
    this.totalElements() === 0 ? 0 : this.pageIndex() * this.pageSize() + 1,
  );
  protected readonly rangeEnd = computed(() =>
    Math.min(this.totalElements(), (this.pageIndex() + 1) * this.pageSize()),
  );

  protected readonly visiblePages = computed(() => {
    const total = this.totalPages();
    const current = this.pageIndex();
    const maxButtons = 5;
    let start = Math.max(0, current - Math.floor(maxButtons / 2));
    const end = Math.min(total - 1, start + maxButtons - 1);
    start = Math.max(0, end - maxButtons + 1);
    const pages: number[] = [];
    for (let i = start; i <= end; i++) {
      pages.push(i);
    }
    return pages;
  });

  private barcodeBuffer = '';
  private lastKeyTime = 0;

  @HostListener('window:keydown', ['$event'])
  handleGlobalKeydown(event: KeyboardEvent): void {
    if (event.key === 'F2') {
      event.preventDefault();
      this.focusScanner();
      return;
    }

    // Ignore if user is currently typing in an input, textarea, or select
    const activeEl = document.activeElement;
    const isInputActive =
      activeEl instanceof HTMLInputElement ||
      activeEl instanceof HTMLTextAreaElement ||
      activeEl instanceof HTMLSelectElement ||
      activeEl?.getAttribute('contenteditable') === 'true';

    if (isInputActive) {
      return;
    }

    const now = Date.now();
    if (now - this.lastKeyTime > 250) {
      this.barcodeBuffer = '';
    }
    this.lastKeyTime = now;

    if (event.key === 'Enter') {
      const code = this.barcodeBuffer.trim();
      this.barcodeBuffer = '';
      if (code.length >= 4 && this.canEdit()) {
        event.preventDefault();
        this.onBarcodeScan(code);
      }
    } else if (event.key.length === 1) {
      this.barcodeBuffer += event.key;
    }
  }

  ngOnInit(): void {
    this.loadPage(0);
  }

  ngOnDestroy(): void {
    if (this.searchTimer) {
      clearTimeout(this.searchTimer);
    }
    this.pageSub?.unsubscribe();
  }

  loadPage(page = this.pageIndex()): void {
    const safePage = Math.max(0, page);
    this.pageIndex.set(safePage);
    this.pageData.set(null);
    this.pageSub?.unsubscribe();

    const showSpinner = this.localPage().totalElements === 0;
    this.loading.set(showSpinner);

    this.pageSub = this.store
      .fetchPage$({
        page: safePage,
        size: this.pageSize(),
        q: this.searchQuery(),
        categoryId: this.selectedCategoryId(),
      })
      .subscribe((res) => {
        if (res.totalPages > 0 && safePage >= res.totalPages) {
          this.loadPage(res.totalPages - 1);
          return;
        }
        this.pageData.set(res);
        this.pageIndex.set(res.page);
        this.loading.set(false);
      });
  }

  focusScanner(): void {
    this.scannerInputRef()?.nativeElement?.focus();
    this.scannerInputRef()?.nativeElement?.select();
  }

  onSearch(query: string): void {
    this.searchQuery.set(query);
    if (this.searchTimer) {
      clearTimeout(this.searchTimer);
      this.searchTimer = null;
    }
    if (!this.store.hasHttpClient()) {
      this.loadPage(0);
      return;
    }
    this.searchTimer = setTimeout(() => {
      this.loadPage(0);
    }, 220);
  }

  onCategoryChange(categoryId: number | null): void {
    this.selectedCategoryId.set(categoryId);
    this.loadPage(0);
  }

  onPageSizeChange(size: number): void {
    const numeric = Number(size);
    if (!Number.isFinite(numeric) || numeric <= 0) return;
    this.pageSize.set(numeric);
    this.loadPage(0);
  }

  goToPage(page: number): void {
    if (page < 0 || page >= this.totalPages() || page === this.pageIndex()) return;
    this.loadPage(page);
    if (typeof window !== 'undefined') {
      window.scrollTo({ top: 0, behavior: 'smooth' });
    }
  }

  onBarcodeScan(codeOverride?: string): void {
    const code = (codeOverride ?? this.scanBarcodeInput()).trim();
    if (!code) {
      return;
    }

    this.scanBarcodeInput.set('');

    // Case 1: Fast Restock Mode is ON (+1 Auto) and product already exists
    const existing = this.store.findByBarcode(code);
    if (this.fastRestockMode() && existing) {
      const cashierName = this.authService.currentUser()?.displayName ?? 'พนักงานคลัง';
      this.store.adjustStock(
        {
          productId: existing.id,
          quantity: 1,
          type: 'RECEIVE',
          note: 'ยิงบาร์โค้ดรับสต็อกด่วน (+1)',
        },
        cashierName,
      );

      const updated = this.store.findById(existing.id) ?? existing;
      this.snackBar.open(
        `⚡ รับสต็อก "${updated.name}" +1 ชิ้น สำเร็จ! (คงเหลือ ${updated.stock})`,
        'ปิด',
        {
          duration: 2500,
        },
      );
      this.loadPage(this.pageIndex());
      this.focusScanner();
      return;
    }

    // Case 2: Open Quick Scan Dialog (New Product Add or Restock/Edit Modal)
    this.dialog
      .open(ProductQuickScanDialogComponent, {
        width: '680px',
        maxWidth: '95vw',
        data: { barcode: code },
      })
      .afterClosed()
      .subscribe((result?: QuickScanDialogResult) => {
        if (result) {
          this.loadPage(this.pageIndex());
        }
        this.focusScanner();
      });
  }

  openQuickRestock(product: Product): void {
    this.dialog
      .open(ProductQuickScanDialogComponent, {
        width: '680px',
        maxWidth: '95vw',
        data: { productId: product.id },
      })
      .afterClosed()
      .subscribe((result?: QuickScanDialogResult) => {
        if (result) {
          this.loadPage(this.pageIndex());
        }
        this.focusScanner();
      });
  }

  openQuickAddDialog(): void {
    this.dialog
      .open(ProductQuickScanDialogComponent, {
        width: '680px',
        maxWidth: '95vw',
      })
      .afterClosed()
      .subscribe((result?: QuickScanDialogResult) => {
        if (result) {
          this.loadPage(0);
        }
        this.focusScanner();
      });
  }

  deleteProduct(product: Product): void {
    if (!confirm(`ลบสินค้า "${product.name}"?`)) return;
    this.store.deleteProduct(product.id);
    this.snackBar.open(`ลบสินค้า "${product.name}" แล้ว`, 'ปิด', { duration: 3000 });
    setTimeout(() => this.loadPage(this.pageIndex()), 150);
  }

  productImage(product: Product): string {
    return getProductImageUrl(product) ?? '';
  }

  categoryName(categoryId: number): string {
    return this.categoryStore.findById(categoryId)?.name ?? '-';
  }

  openBulkImport(): void {
    this.dialog
      .open(ProductBulkImportDialogComponent, { width: '640px', maxWidth: '95vw' })
      .afterClosed()
      .subscribe((result?: { created: number; errors: string[] }) => {
        if (!result) {
          return;
        }
        const message =
          result.errors.length > 0
            ? `นำเข้า ${result.created} รายการ (มีข้อผิดพลาด ${result.errors.length} บรรทัด)`
            : `นำเข้าสินค้า ${result.created} รายการสำเร็จ`;
        this.snackBar.open(message, 'ปิด', { duration: 4000 });
        this.loadPage(0);
      });
  }
}
