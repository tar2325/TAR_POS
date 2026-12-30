import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SaleStoreService } from '../../../core/services/sale-store.service';
import { ProductSalesSummary } from '../../../models/sale.model';
import { SalesReportComponent } from './sales-report.component';

const product = (name: string, qty: number, sales: number, cost: number): ProductSalesSummary => ({
  productId: qty,
  productName: name,
  sku: `P${qty}`,
  barcode: '',
  quantitySold: qty,
  totalSales: sales,
  totalCost: cost,
  grossProfit: sales - cost,
  profitMarginPercent: ((sales - cost) / sales) * 100,
});

describe('SalesReportComponent page', () => {
  function render() {
    TestBed.configureTestingModule({
      imports: [SalesReportComponent],
      providers: [provideRouter([])],
    });
    const store = TestBed.inject(SaleStoreService);
    const base = store.getSummaryByPeriod('today');
    vi.spyOn(store, 'getSummaryByPeriod').mockReturnValue({
      ...base,
      products: [product('น้ำดื่ม', 3, 30, 18), product('มาม่า', 2, 30, 22)],
    });
    const fixture = TestBed.createComponent(SalesReportComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('shows the export and print buttons', () => {
    const text = (render().nativeElement as HTMLElement).textContent;
    expect(text).toContain('ส่งออก CSV');
    expect(text).toContain('พิมพ์รายงาน');
  });

  it('totals the products listed in the table', () => {
    const foot = (render().nativeElement as HTMLElement).querySelector('tfoot')?.textContent;
    expect(foot).toContain('5');
    expect(foot).toContain('฿60.00');
    expect(foot).toContain('฿40.00');
    expect(foot).toContain('฿20.00');
    expect(foot).toContain('33.3%');
  });

  it('totals only the products that match the search', () => {
    const fixture = render();
    const input = (fixture.nativeElement as HTMLElement).querySelector<HTMLInputElement>(
      '.adm-search input',
    )!;
    input.value = 'มาม่า';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    const foot = (fixture.nativeElement as HTMLElement).querySelector('tfoot')?.textContent;
    expect(foot).toContain('฿30.00');
    expect(foot).not.toContain('฿60.00');
  });
});
