import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Product } from '../../models/product.model';
import { ReceiptData } from '../../models/receipt.model';
import { CategoryStoreService } from './category-store.service';
import { ProductStoreService } from './product-store.service';
import { SaleStoreService } from './sale-store.service';

const product = (id: number, stock: number): Product => ({
  id,
  sku: `P${id}`,
  barcode: `885000000000${id}`,
  name: `สินค้า ${id}`,
  price: 10,
  costPrice: 5,
  categoryId: 1,
  stock,
  minStock: 1,
  active: true,
});

describe('requests sent by the stores', () => {
  let http: HttpTestingController;
  let products: ProductStoreService;

  const pending = (path: string) =>
    http.match((r) => r.url.endsWith(path)).filter((r) => !r.cancelled);

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    products = TestBed.inject(ProductStoreService);
  });

  function receipt(): ReceiptData {
    return {
      receiptNo: 'R1',
      createdAt: new Date(),
      cashierName: 'ก',
      shiftId: 7,
      paymentMethod: 'CASH',
      receivedAmount: 100,
      items: [{ product: product(1, 20), quantity: 3 }],
      summary: { subtotal: 30, discount: 0, tax: 0, total: 30, itemCount: 3 },
    } as ReceiptData;
  }

  it('asks for each list once when a page opens', () => {
    const categories = TestBed.inject(CategoryStoreService);
    categories.loadCategories();
    products.loadProducts();
    products.loadProducts();
    expect(pending('/products').length).toBe(1);
    expect(pending('/categories').length).toBe(1);
  });

  it('can ask again after the first answer or a failure', () => {
    pending('/products')[0].flush([product(1, 20)]);
    products.loadProducts();
    pending('/products')[0].error(new ProgressEvent('error'));
    products.loadProducts();
    expect(pending('/products').length).toBe(1);
  });

  it('does not load stock history until a page needs it', () => {
    TestBed.inject(SaleStoreService);
    expect(pending('/stock/movements').length).toBe(0);
    expect(pending('/sales').length).toBe(0);
  });

  it('updates stock from the bill instead of downloading every product again', () => {
    pending('/products')[0].flush([product(1, 20), product(2, 5)]);
    const sales = TestBed.inject(SaleStoreService);
    sales.checkout$(receipt(), 'ก').subscribe();
    pending('/sales')[0].flush({ receiptNo: 'R1', items: [{ productId: 1, quantity: 3 }] });

    expect(products.findById(1)?.stock).toBe(17);
    expect(products.findById(2)?.stock).toBe(5);
    expect(pending('/products').length).toBe(0);
    expect(pending('/stock/movements').length).toBe(0);
    expect(pending('/shifts').length).toBe(1);
  });

  it('replaces a list requested before the sale, because its stock is out of date', () => {
    const sales = TestBed.inject(SaleStoreService);
    sales.checkout$(receipt(), 'ก').subscribe();
    pending('/sales')[0].flush({ receiptNo: 'R1', items: [{ productId: 1, quantity: 3 }] });
    const open = pending('/products');
    expect(open.length).toBe(1);
    open[0].flush([product(1, 17)]);
    expect(products.findById(1)?.stock).toBe(17);
  });

  it('downloads products again when the server refuses the bill', () => {
    pending('/products')[0].flush([product(1, 20)]);
    const sales = TestBed.inject(SaleStoreService);
    sales.checkout$(receipt(), 'ก').subscribe({ error: () => undefined });
    pending('/sales')[0].flush({ message: 'ราคาเปลี่ยน' }, { status: 409, statusText: 'Conflict' });
    expect(pending('/products').length).toBe(1);
  });

  it('puts stock back after a refund', () => {
    pending('/products')[0].flush([product(1, 17)]);
    const sales = TestBed.inject(SaleStoreService);
    sales.refundSale('R1', 7, 'ก').subscribe();
    pending('/refund')[0].flush({ receiptNo: 'R1', items: [{ productId: 1, quantity: 3 }] });
    expect(products.findById(1)?.stock).toBe(20);
    expect(pending('/products').length).toBe(0);
  });

  it('sends an import as one request', () => {
    pending('/products')[0].flush([]);
    products.bulkCreateProducts(
      [
        { line: 1, sku: 'N1', name: 'ก', stock: 1, price: 5 },
        { line: 2, sku: 'N2', name: 'ข', stock: 1, price: 5 },
      ],
      1,
    );
    expect(pending('/products').length).toBe(0);
    expect(pending('/products/bulk').length).toBe(1);
  });
});
