import { Injectable, computed, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, Subscription, catchError, of, tap, throwError } from 'rxjs';
import { DailySalesSummary, ProductSalesSummary, ReportPeriod, SaleItem, SaleOrder } from '../../models/sale.model';
import { ReceiptData } from '../../models/receipt.model';
import { ProductStoreService } from './product-store.service';
import { CategoryStoreService } from './category-store.service';
import { ShiftStoreService } from './shift-store.service';
import { getMockSales } from '../data/mock-sales.data';
import { environment } from '../../../environments/environment';

const STORAGE_KEY = 'pos_sales_history';

@Injectable({ providedIn: 'root' })
export class SaleStoreService {
  private readonly http = inject(HttpClient, { optional: true });
  private readonly productStore = inject(ProductStoreService);
  private readonly categoryStore = inject(CategoryStoreService);
  private readonly shiftStore = inject(ShiftStoreService);

  private readonly orders = signal<SaleOrder[]>(this.loadOrders());

  private ordersRequest?: Subscription;

  readonly orderList = this.orders.asReadonly();

  readonly todaySummary = computed<DailySalesSummary>(() => {
    return this.getSummaryByPeriod('today');
  });

  loadServerOrders(): void {
    if (typeof window === 'undefined' || !this.http) return;
    if (this.ordersRequest && !this.ordersRequest.closed) return;
    this.ordersRequest = this.http.get<SaleOrder[]>(`${environment.apiUrl}/sales`).subscribe({
      next: (serverOrders) => {
        if (Array.isArray(serverOrders)) {
          this.orders.set(serverOrders);
          this.persistOrders(serverOrders);
        }
      },
      error: (err) => console.warn('Failed to load sales from API, using cached data:', err?.message || err),
    });
  }

  /**
   * Records a sale from POS terminal checkout
   */
  recordSale(receipt: ReceiptData, cashierName: string): SaleOrder {
    const saleItems: SaleItem[] = receipt.items.map((item) => {
      const liveProduct = this.productStore.findById(item.product.id);
      const costPrice = liveProduct?.costPrice ?? item.product.costPrice ?? 0;
      const price = item.product.price;
      const quantity = item.quantity;
      const lineCost = Math.round(costPrice * quantity * 100) / 100;
      const lineTotal = Math.round(price * quantity * 100) / 100;
      const lineProfit = Math.round((lineTotal - lineCost) * 100) / 100;
      const marginPercent = lineTotal > 0 ? Math.round((lineProfit / lineTotal) * 10000) / 100 : 0;

      const category = liveProduct?.categoryId
        ? this.categoryStore.findById(liveProduct.categoryId)?.name
        : undefined;

      // Automatically adjust inventory
      this.productStore.adjustStock(
        {
          productId: item.product.id,
          quantity: -quantity,
          type: 'SALE',
          note: `ขายสินค้า บิล ${receipt.receiptNo}`,
        },
        cashierName,
      );

      return {
        productId: item.product.id,
        productName: item.product.name,
        sku: item.product.sku,
        barcode: item.product.barcode,
        categoryName: category,
        quantity,
        costPrice,
        price,
        lineCost,
        lineTotal,
        lineProfit,
        marginPercent,
      };
    });

    const totalCost = Math.round(saleItems.reduce((acc, it) => acc + it.lineCost, 0) * 100) / 100;
    const totalRevenue = Math.round(receipt.summary.total * 100) / 100;
    const grossProfit = Math.round((totalRevenue - totalCost) * 100) / 100;
    const profitMarginPercent = totalRevenue > 0 ? Math.round((grossProfit / totalRevenue) * 10000) / 100 : 0;
    const itemCount = receipt.items.reduce((acc, it) => acc + it.quantity, 0);

    const paymentMethod = receipt.paymentMethod ?? 'CASH';
    const receivedAmount =
      receipt.receivedAmount ?? (paymentMethod === 'TRANSFER' ? totalRevenue : totalRevenue);
    const changeAmount =
      receipt.changeAmount ?? Math.max(0, Math.round((receivedAmount - totalRevenue) * 100) / 100);

    const newOrder: SaleOrder = {
      id: receipt.receiptNo,
      shiftId: receipt.shiftId,
      receiptNo: receipt.receiptNo,
      createdAt: receipt.createdAt instanceof Date ? receipt.createdAt.toISOString() : new Date(receipt.createdAt).toISOString(),
      cashierName: cashierName || receipt.cashierName || 'พนักงานขาย',
      paymentMethod,
      receivedAmount,
      changeAmount,
      items: saleItems,
      itemCount,
      subtotal: receipt.summary.subtotal,
      discount: receipt.summary.discount,
      tax: receipt.summary.tax,
      total: totalRevenue,
      totalCost,
      grossProfit,
      profitMarginPercent,
      refunded: false,
    };

    this.orders.update((list) => {
      const updated = [newOrder, ...list];
      this.persistOrders(updated);
      return updated;
    });

    if (this.http && receipt.shiftId != null) {
      this.http.post<SaleOrder>(`${environment.apiUrl}/sales`, {
        shiftId: receipt.shiftId,
        receiptNo: receipt.receiptNo,
        cashierName: newOrder.cashierName,
        paymentMethod,
        receivedAmount,
        changeAmount,
        discount: newOrder.discount,
        tax: newOrder.tax,
        items: receipt.items.map((it) => ({
          productId: it.product.id,
          quantity: it.quantity,
          price: it.product.price,
        })),
      }).subscribe({
        next: (saved) => {
          this.productStore.applySavedBill(saved.items, -1);
          this.shiftStore.loadShifts().subscribe();
        },
        error: (err) => console.error('Failed to sync sale to API:', err),
      });
    }

    return newOrder;
  }

  /**
   * Atomic checkout flow (matches htdocs QuickPOS):
   * Calls POST /sales FIRST with shiftId, paymentMethod, receivedAmount, and only updates
   * local state / returns success after backend commits.
   */
  checkout$(receipt: ReceiptData, cashierName: string): Observable<SaleOrder> {
    const paymentMethod = receipt.paymentMethod ?? 'CASH';
    const totalRevenue = Math.round(receipt.summary.total * 100) / 100;
    const receivedAmount =
      receipt.receivedAmount ?? (paymentMethod === 'TRANSFER' ? totalRevenue : totalRevenue);
    const changeAmount =
      receipt.changeAmount ?? Math.max(0, Math.round((receivedAmount - totalRevenue) * 100) / 100);

    if (!this.http || receipt.shiftId == null) {
      const localOrder = this.recordSale(receipt, cashierName);
      this.shiftStore.recordLocalSale(paymentMethod, totalRevenue);
      return of(localOrder);
    }

    return this.http
      .post<SaleOrder>(`${environment.apiUrl}/sales`, {
        shiftId: receipt.shiftId,
        receiptNo: receipt.receiptNo,
        cashierName: cashierName || receipt.cashierName || 'พนักงานขาย',
        paymentMethod,
        receivedAmount,
        changeAmount,
        discount: receipt.summary.discount,
        tax: receipt.summary.tax,
        items: receipt.items.map((it) => ({
          productId: it.product.id,
          quantity: it.quantity,
          price: it.product.price,
        })),
      })
      .pipe(
        tap((saved) => {
          this.orders.update((list) => {
            const updated = [saved, ...list.filter((o) => o.receiptNo !== saved.receiptNo)];
            this.persistOrders(updated);
            return updated;
          });
          this.productStore.applySavedBill(saved.items, -1);
          this.shiftStore.loadShifts().subscribe();
        }),
        catchError((err) => {
          // ราคาหรือสต็อกบนจอไม่ตรงกับเซิร์ฟเวอร์แล้ว
          if (err?.status === 409) this.productStore.loadProducts();
          if (err?.status === 0 && !environment.production) {
            const localOrder = this.recordSale(receipt, cashierName);
            this.shiftStore.recordLocalSale(paymentMethod, totalRevenue);
            return of(localOrder);
          }
          return throwError(() => err);
        }),
      );
  }

  /**
   * Lists all bills belonging to a cashier shift.
   */
  loadShiftOrders(shiftId: number): Observable<SaleOrder[]> {
    const localFiltered = this.orders().filter((o) => o.shiftId === shiftId);
    if (!this.http) {
      return of(localFiltered);
    }
    return this.http.get<SaleOrder[]>(`${environment.apiUrl}/sales/shift/${shiftId}`).pipe(
      catchError(() => of(localFiltered)),
    );
  }

  /**
   * Refunds a sale order, restoring stock and updating shift totals.
   */
  refundSale(receiptNo: string, shiftId: number, cashierName: string): Observable<SaleOrder> {
    if (!this.http) {
      return of(this.applyLocalRefund(receiptNo, cashierName));
    }
    return this.http
      .post<SaleOrder>(`${environment.apiUrl}/sales/${encodeURIComponent(receiptNo)}/refund`, {
        shiftId,
      })
      .pipe(
        tap((refundedOrder) => {
          this.orders.update((list) => {
            const updated = list.map((o) => (o.receiptNo === receiptNo ? refundedOrder : o));
            this.persistOrders(updated);
            return updated;
          });
          this.productStore.applySavedBill(refundedOrder.items, 1);
          this.shiftStore.loadShifts().subscribe();
        }),
        catchError((err) => {
          if (err?.status === 0 && !environment.production) {
            return of(this.applyLocalRefund(receiptNo, cashierName));
          }
          return throwError(() => err);
        }),
      );
  }

  private applyLocalRefund(receiptNo: string, cashierName: string): SaleOrder {
    const target = this.orders().find((o) => o.receiptNo === receiptNo);
    if (!target) {
      throw new Error(`ไม่พบใบเสร็จเลขที่ ${receiptNo}`);
    }
    for (const item of target.items) {
      this.productStore.adjustStock(
        {
          productId: item.productId,
          quantity: item.quantity,
          type: 'REFUND',
          note: `คืนสินค้า บิล ${receiptNo}`,
        },
        cashierName,
      );
    }
    const refundedOrder: SaleOrder = {
      ...target,
      refunded: true,
      refundedAt: new Date().toISOString(),
      refundedBy: cashierName,
    };
    this.orders.update((list) => {
      const updated = list.map((o) => (o.receiptNo === receiptNo ? refundedOrder : o));
      this.persistOrders(updated);
      return updated;
    });
    const method = target.paymentMethod === 'TRANSFER' ? 'TRANSFER' : 'CASH';
    this.shiftStore.recordLocalSale(method, target.total, true);
    return refundedOrder;
  }

  /**
   * Aggregates sales by period preset
   */
  getSummaryByPeriod(period: ReportPeriod, customStart?: Date, customEnd?: Date): DailySalesSummary {
    const now = new Date();
    let startDate: Date;
    let endDate: Date;
    let label: string;

    switch (period) {
      case 'today': {
        startDate = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 0, 0, 0, 0);
        endDate = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 23, 59, 59, 999);
        label = 'วันนี้';
        break;
      }
      case 'yesterday': {
        const y = new Date(now);
        y.setDate(y.getDate() - 1);
        startDate = new Date(y.getFullYear(), y.getMonth(), y.getDate(), 0, 0, 0, 0);
        endDate = new Date(y.getFullYear(), y.getMonth(), y.getDate(), 23, 59, 59, 999);
        label = 'เมื่อวานนี้';
        break;
      }
      case 'last7days': {
        const d = new Date(now);
        d.setDate(d.getDate() - 6);
        startDate = new Date(d.getFullYear(), d.getMonth(), d.getDate(), 0, 0, 0, 0);
        endDate = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 23, 59, 59, 999);
        label = '7 วันล่าสุด';
        break;
      }
      case 'last30days': {
        const d = new Date(now);
        d.setDate(d.getDate() - 29);
        startDate = new Date(d.getFullYear(), d.getMonth(), d.getDate(), 0, 0, 0, 0);
        endDate = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 23, 59, 59, 999);
        label = '30 วันล่าสุด';
        break;
      }
      case 'custom': {
        startDate = customStart
          ? new Date(customStart.getFullYear(), customStart.getMonth(), customStart.getDate(), 0, 0, 0, 0)
          : new Date(now.getFullYear(), now.getMonth(), now.getDate(), 0, 0, 0, 0);
        endDate = customEnd
          ? new Date(customEnd.getFullYear(), customEnd.getMonth(), customEnd.getDate(), 23, 59, 59, 999)
          : new Date(now.getFullYear(), now.getMonth(), now.getDate(), 23, 59, 59, 999);
        label = `${startDate.toLocaleDateString('th-TH')} - ${endDate.toLocaleDateString('th-TH')}`;
        break;
      }
    }

    return this.aggregateOrders(startDate, endDate, label);
  }

  private aggregateOrders(startDate: Date, endDate: Date, periodLabel: string): DailySalesSummary {
    const startMs = startDate.getTime();
    const endMs = endDate.getTime();

    const filtered = this.orders().filter((order) => {
      if (order.refunded) return false;
      const time = new Date(order.createdAt).getTime();
      return time >= startMs && time <= endMs;
    });

    const orderCount = filtered.length;
    let totalItemsSold = 0;
    let totalRevenue = 0;
    let totalCost = 0;

    const productMap = new Map<number, ProductSalesSummary>();

    for (const order of filtered) {
      totalRevenue += order.total;
      totalCost += order.totalCost;

      for (const item of order.items) {
        totalItemsSold += item.quantity;

        const existing = productMap.get(item.productId);
        if (existing) {
          existing.quantitySold += item.quantity;
          existing.totalSales += item.lineTotal;
          existing.totalCost += item.lineCost;
          existing.grossProfit += item.lineProfit;
          existing.profitMarginPercent =
            existing.totalSales > 0
              ? Math.round((existing.grossProfit / existing.totalSales) * 10000) / 100
              : 0;
        } else {
          productMap.set(item.productId, {
            productId: item.productId,
            productName: item.productName,
            sku: item.sku,
            barcode: item.barcode,
            categoryName: item.categoryName,
            quantitySold: item.quantity,
            totalSales: item.lineTotal,
            totalCost: item.lineCost,
            grossProfit: item.lineProfit,
            profitMarginPercent: item.marginPercent,
          });
        }
      }
    }

    totalRevenue = Math.round(totalRevenue * 100) / 100;
    totalCost = Math.round(totalCost * 100) / 100;
    const grossProfit = Math.round((totalRevenue - totalCost) * 100) / 100;
    const profitMarginPercent = totalRevenue > 0 ? Math.round((grossProfit / totalRevenue) * 10000) / 100 : 0;

    const products = Array.from(productMap.values()).sort((a, b) => b.totalSales - a.totalSales);

    return {
      date: periodLabel,
      orderCount,
      totalItemsSold,
      totalRevenue,
      totalCost,
      grossProfit,
      profitMarginPercent,
      products,
      orders: filtered,
    };
  }

  private loadOrders(): SaleOrder[] {
    if (typeof window === 'undefined') {
      return environment.production ? [] : getMockSales();
    }
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) {
      const initial = environment.production ? [] : getMockSales();
      if (!environment.production && initial.length > 0) {
        this.persistOrders(initial);
      }
      return initial;
    }
    try {
      return JSON.parse(raw);
    } catch {
      return environment.production ? [] : getMockSales();
    }
  }

  private persistOrders(orders: SaleOrder[]): void {
    if (typeof window === 'undefined') return;
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(orders));
    } catch (e) {
      console.error('Failed to persist sales orders to localStorage', e);
    }
  }

  resetData(): void {
    const initial = environment.production ? [] : getMockSales();
    this.orders.set(initial);
    this.persistOrders(initial);
  }
}
