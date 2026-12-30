import {
  AfterViewInit,
  Component,
  OnInit,
  computed,
  DestroyRef,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { CurrencyPipe, DatePipe } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { interval } from 'rxjs';
import { RouterLink } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { MatSnackBar, MatSnackBarModule } from '@angular/material/snack-bar';
import { MatIconModule } from '@angular/material/icon';
import { AuthService } from '../../../core/services/auth.service';
import { ProductStoreService } from '../../../core/services/product-store.service';
import { CategoryStoreService } from '../../../core/services/category-store.service';
import { SaleStoreService } from '../../../core/services/sale-store.service';
import { ShiftStoreService } from '../../../core/services/shift-store.service';
import { getProductImageUrl } from '../../../core/utils/product-image.util';
import { Product, StockAdjustDialogData } from '../../../models/product.model';
import { CartService } from '../services/cart.service';
import { BarcodeInputComponent } from '../components/barcode-input/barcode-input.component';
import { CartPanelComponent } from '../components/cart-panel/cart-panel.component';
import { StockAdjustDialogComponent } from '../components/stock-adjust-dialog/stock-adjust-dialog.component';
import { ReceiptDialogComponent } from '../components/receipt-dialog/receipt-dialog.component';
import {
  ShiftDialogComponent,
  ShiftDialogData,
} from '../components/shift-dialog/shift-dialog.component';
import {
  PaymentDialogComponent,
  PaymentDialogData,
  PaymentDialogResult,
} from '../components/payment-dialog/payment-dialog.component';
import {
  ShiftBillsDialogComponent,
  ShiftBillsDialogData,
} from '../components/shift-bills-dialog/shift-bills-dialog.component';
import { PrinterSettingsDialogComponent } from '../components/printer-settings-dialog/printer-settings-dialog.component';
import { ReceiptData } from '../../../models/receipt.model';
import { ShiftSummary } from '../../../models/shift.model';

@Component({
  selector: 'app-pos-terminal',
  imports: [
    CurrencyPipe,
    DatePipe,
    RouterLink,
    BarcodeInputComponent,
    CartPanelComponent,
    MatSnackBarModule,
    MatIconModule,
  ],
  templateUrl: './pos-terminal.component.html',
  styleUrl: './pos-terminal.component.scss',
})
export class PosTerminalComponent implements OnInit, AfterViewInit {
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialog = inject(MatDialog);
  private readonly snackBar = inject(MatSnackBar);
  private readonly authService = inject(AuthService);
  private readonly productStore = inject(ProductStoreService);
  private readonly categoryStore = inject(CategoryStoreService);
  private readonly saleStore = inject(SaleStoreService);
  private readonly shiftStore = inject(ShiftStoreService);
  private readonly cartService = inject(CartService);
  private readonly barcodeInput = viewChild(BarcodeInputComponent);

  protected readonly cashierName = computed(
    () => this.authService.currentUser()?.displayName ?? '',
  );
  protected readonly currentShift = this.shiftStore.currentShift;
  protected readonly shiftLoading = this.shiftStore.loading;
  protected readonly processingCheckout = signal(false);
  protected readonly cartItems = this.cartService.cartItems;
  protected readonly summary = this.cartService.summary;
  protected readonly categories = this.categoryStore.activeCategories;
  protected readonly selectedCategory = signal<number | 'all'>('all');
  protected readonly query = signal('');
  protected readonly imageErrors = signal<ReadonlySet<number>>(new Set());
  protected readonly filteredProducts = computed(() => {
    const keyword = this.query().trim().toLowerCase();
    const category = this.selectedCategory();
    const products = this.productStore.activeProducts();
    // ค้นหาทุกหมวด จะได้ไม่พลาดสินค้าที่อยู่หมวดอื่น
    if (keyword) {
      return products.filter((product) =>
        [product.name, product.sku, product.barcode].some((text) =>
          (text ?? '').toLowerCase().includes(keyword),
        ),
      );
    }
    if (category === 'all') {
      return products;
    }
    return products.filter((product) => product.categoryId === category);
  });
  protected readonly now = signal(new Date());

  ngOnInit(): void {
    this.categoryStore.loadCategories();
    this.productStore.loadProducts();
    this.shiftStore.loadShifts().subscribe();
  }

  ngAfterViewInit(): void {
    this.focusBarcode();
    interval(30_000)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.now.set(new Date()));
  }

  openShiftDialog(): void {
    const data: ShiftDialogData = { mode: 'open' };
    this.dialog
      .open(ShiftDialogComponent, { width: '440px', maxWidth: '95vw', disableClose: true, data })
      .afterClosed()
      .subscribe((opened: ShiftSummary | null) => {
        if (opened) {
          this.toast(`เปิดกะ #${opened.id} สำเร็จ`, 'success');
          this.focusBarcode();
        }
      });
  }

  closeShiftDialog(): void {
    const shift = this.currentShift();
    if (!shift) return;
    if (this.cartItems().length > 0) {
      this.toast('กรุณาชำระเงินหรือล้างตะกร้าก่อนปิดกะ', 'error');
      return;
    }
    this.shiftStore.loadShifts().subscribe(() => {
      const latestShift = this.currentShift();
      if (!latestShift) return;
      const data: ShiftDialogData = { mode: 'close', shift: latestShift };
      this.dialog
        .open(ShiftDialogComponent, { width: '460px', maxWidth: '95vw', disableClose: true, data })
        .afterClosed()
        .subscribe((closed: ShiftSummary | null) => {
          if (closed) {
            this.toast(`ปิดกะ #${closed.id} สำเร็จ`, 'success');
          }
        });
    });
  }

  openShiftBillsDialog(): void {
    const shift = this.currentShift();
    if (!shift) {
      this.toast('กรุณาเปิดกะก่อนดูบิลในกะ', 'error');
      return;
    }
    const data: ShiftBillsDialogData = {
      shift,
      cashierName: this.cashierName() || 'พนักงานขาย',
    };
    this.dialog.open(ShiftBillsDialogComponent, {
      width: '620px',
      maxWidth: '95vw',
      data,
    });
  }

  openPrinterSettingsDialog(): void {
    this.dialog.open(PrinterSettingsDialogComponent, {
      width: '560px',
      maxWidth: '95vw',
    });
  }

  onBarcodeScanned(text: string): void {
    if (!this.ensureShiftOpen()) return;
    const matches = this.filteredProducts();
    const product =
      this.productStore.findByBarcode(text) ?? (matches.length === 1 ? matches[0] : undefined);
    if (!product && matches.length > 1) {
      this.toast(`พบ ${matches.length} รายการ แตะเลือกสินค้าที่ต้องการ`, 'success');
      return;
    }
    this.barcodeInput()?.clear();
    if (!product) {
      this.toast(`ไม่พบสินค้า "${text}"`, 'error');
      return;
    }
    this.tryAdd(product);
  }

  onProductClick(product: Product): void {
    if (!this.ensureShiftOpen()) return;
    this.tryAdd(product);
  }

  selectCategory(category: number | 'all'): void {
    this.barcodeInput()?.clear();
    this.selectedCategory.set(category);
  }

  productImage(product: Product): string {
    return getProductImageUrl(product) ?? '';
  }

  quantityOf(productId: number): number {
    return this.cartService.getQuantity(productId);
  }

  categoryIcon(categoryId: number): string {
    return this.categoryStore.findById(categoryId)?.icon ?? 'category';
  }

  showProductImage(product: Product): boolean {
    return !!this.productImage(product) && !this.imageErrors().has(product.id);
  }

  onImageError(productId: number): void {
    this.imageErrors.update((ids) => new Set([...ids, productId]));
  }

  onIncrease(productId: number): void {
    const product = this.productStore.findById(productId);
    if (!product) return;
    if (this.cartService.increaseQuantity(productId)) {
      this.cartService.syncProductData();
      this.focusBarcode();
      return;
    }
    this.openStockDialog(product, this.cartService.getQuantity(productId) + 1);
  }

  onDecrease(productId: number): void {
    this.cartService.decreaseQuantity(productId);
    this.focusBarcode();
  }

  onRemove(productId: number): void {
    this.cartService.removeItem(productId);
    this.focusBarcode();
  }

  onClear(): void {
    this.cartService.clear();
    this.focusBarcode();
  }

  onCheckout(): void {
    const items = this.cartItems();
    if (!items.length || this.processingCheckout()) return;
    if (!this.ensureShiftOpen()) return;

    const shift = this.currentShift()!;
    const currentSummary = { ...this.summary() };
    const paymentData: PaymentDialogData = {
      total: currentSummary.total,
      itemCount: currentSummary.itemCount,
    };

    this.dialog
      .open(PaymentDialogComponent, {
        width: '940px',
        maxWidth: '96vw',
        disableClose: true,
        data: paymentData,
      })
      .afterClosed()
      .subscribe((payment: PaymentDialogResult | null) => {
        if (!payment) {
          this.focusBarcode();
          return;
        }

        const cashier = this.cashierName() || 'พนักงานขาย';
        const receipt: ReceiptData = {
          receiptNo: `RCP-${Date.now().toString().slice(-8)}`,
          createdAt: new Date(),
          cashierName: cashier,
          shiftId: shift.id,
          paymentMethod: payment.paymentMethod,
          receivedAmount: payment.receivedAmount,
          changeAmount: payment.changeAmount,
          items: structuredClone(items),
          summary: currentSummary,
        };

        this.processingCheckout.set(true);
        this.saleStore.checkout$(receipt, cashier).subscribe({
          next: (saved) => {
            this.processingCheckout.set(false);
            this.cartService.clear();
            this.toast('ชำระเงินและบันทึกการขายสำเร็จ', 'success');

            const finalReceipt: ReceiptData = {
              ...receipt,
              receiptNo: saved.receiptNo || receipt.receiptNo,
              receivedAmount: saved.receivedAmount ?? receipt.receivedAmount,
              changeAmount: saved.changeAmount ?? receipt.changeAmount,
            };

            this.dialog
              .open(ReceiptDialogComponent, {
                width: '480px',
                maxWidth: '95vw',
                panelClass: 'receipt-dialog-panel',
                data: finalReceipt,
              })
              .afterClosed()
              .subscribe(() => this.focusBarcode());
          },
          error: (err) => {
            this.processingCheckout.set(false);
            this.toast(
              err?.error?.message || 'ไม่สามารถบันทึกการขายได้ กรุณาตรวจสอบอีกครั้ง',
              'error',
            );
            this.focusBarcode();
          },
        });
      });
  }

  private ensureShiftOpen(): boolean {
    if (this.currentShift()) return true;
    this.toast('กรุณาเปิดกะการขายก่อนทำรายการ', 'error');
    this.openShiftDialog();
    return false;
  }

  private tryAdd(product: Product): void {
    const qty = this.cartService.getQuantity(product.id);
    if (this.productStore.canAddQuantity(product.id, qty, 1)) {
      this.cartService.addProduct(product);
      this.cartService.syncProductData();
      this.toast(`เพิ่ม ${product.name}`, 'success');
      this.focusBarcode();
      return;
    }
    this.openStockDialog(product, qty + 1);
  }

  private openStockDialog(product: Product, neededQty: number): void {
    const data: StockAdjustDialogData = {
      product,
      neededQty,
      message: `สินค้า "${product.name}" สต็อกไม่พอ — เพิ่มสต็อกด้วยตนเอง`,
    };
    this.dialog
      .open(StockAdjustDialogComponent, { width: '420px', disableClose: true, data })
      .afterClosed()
      .subscribe((result) => {
        if (!result) {
          this.focusBarcode();
          return;
        }
        this.cartService.syncProductData();
        const latest = this.productStore.findById(product.id);
        if (latest && this.cartService.addProduct(latest)) {
          this.cartService.syncProductData();
          this.toast(`เพิ่มสต็อก ${result.addedQty} ชิ้น และใส่ตะกร้าแล้ว`, 'success');
        }
        this.focusBarcode();
      });
  }

  private focusBarcode(): void {
    // มือถือไม่ต้องโฟกัส ไม่งั้นแป้นพิมพ์เด้งขึ้นมาทุกครั้งที่แตะสินค้า
    if (globalThis.matchMedia?.('(max-width: 599px) and (pointer: coarse)').matches) return;
    queueMicrotask(() => this.barcodeInput()?.focus());
  }

  private toast(message: string, type: 'success' | 'error'): void {
    this.snackBar.open(message, 'ปิด', {
      duration: 2500,
      panelClass: type === 'error' ? 'snack-error' : 'snack-success',
      horizontalPosition: 'center',
      verticalPosition: 'top',
    });
  }
}
