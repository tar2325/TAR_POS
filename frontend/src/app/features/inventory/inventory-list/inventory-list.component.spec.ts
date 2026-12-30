import { registerLocaleData } from '@angular/common';
import localeTh from '@angular/common/locales/th';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '../../../core/services/auth.service';
import { ProductStoreService } from '../../../core/services/product-store.service';
import { InventoryListComponent } from './inventory-list.component';

registerLocaleData(localeTh);

describe('InventoryListComponent', () => {
  let fixture: ComponentFixture<InventoryListComponent>;
  let store: ProductStoreService;
  const root = () => fixture.nativeElement as HTMLElement;
  const rowOf = (name: string) =>
    [...root().querySelectorAll('tbody tr')].find((tr) => tr.textContent?.includes(name));

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [InventoryListComponent],
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { currentUser: () => null, hasRole: () => true } },
      ],
    });
    store = TestBed.inject(ProductStoreService);
    fixture = TestBed.createComponent(InventoryListComponent);
    fixture.detectChanges();
  });

  it('lists sold out products first, then low ones, then the rest', () => {
    const statuses = [...root().querySelectorAll('tbody .adm-chip')].map((el) =>
      el.textContent?.trim(),
    );
    const rank = { หมด: 0, ใกล้หมด: 1, ปกติ: 2 } as Record<string, number>;
    const ranks = statuses.map((s) => rank[s!]);
    expect(new Set(ranks).size).toBeGreaterThan(1);
    expect(ranks).toEqual([...ranks].sort());
  });

  it('shows new stock as soon as the store changes', () => {
    const product = store.productList().find((p) => p.stock > p.minStock)!;
    store.adjustStock({ productId: product.id, quantity: 1000, type: 'RECEIVE' }, 'สมศรี');
    fixture.detectChanges();
    expect(rowOf(product.name)?.textContent).toContain(String(product.stock + 1000));
  });

  it('names stock movements in Thai', () => {
    const product = store.productList()[0];
    store.adjustStock({ productId: product.id, quantity: 7, type: 'RECEIVE' }, 'สมศรี');
    [...root().querySelectorAll<HTMLButtonElement>('.adm-seg button')]
      .find((b) => b.textContent?.includes('ประวัติ'))!
      .click();
    fixture.detectChanges();
    const row = rowOf(product.name)?.textContent;
    expect(row).toContain('รับเข้า');
    expect(row).toContain('+7');
    expect(row).not.toContain('RECEIVE');
  });
});
