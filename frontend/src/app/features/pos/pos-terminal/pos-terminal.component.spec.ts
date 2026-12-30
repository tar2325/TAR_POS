import { registerLocaleData } from '@angular/common';
import localeTh from '@angular/common/locales/th';
import { HttpClient } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ProductStoreService } from '../../../core/services/product-store.service';
import { ShiftStoreService } from '../../../core/services/shift-store.service';
import { CartService } from '../services/cart.service';
import { PosTerminalComponent } from './pos-terminal.component';

registerLocaleData(localeTh);

describe('PosTerminalComponent', () => {
  let fixture: ComponentFixture<PosTerminalComponent>;
  let root: HTMLElement;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      imports: [PosTerminalComponent],
      // ไม่มี HttpClient = store ทำงานในหน่วยความจำ
      providers: [provideRouter([]), { provide: HttpClient, useValue: null }],
    });
    TestBed.inject(ShiftStoreService).openShift(500).subscribe();
    fixture = TestBed.createComponent(PosTerminalComponent);
    fixture.detectChanges();
    root = fixture.nativeElement as HTMLElement;
  });

  afterEach(() => localStorage.clear());

  function type(text: string, enter = false): void {
    const input = root.querySelector<HTMLInputElement>('app-barcode-input input')!;
    input.value = text;
    input.dispatchEvent(new Event('input'));
    if (enter) input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));
    fixture.detectChanges();
  }

  const cards = () => Array.from(root.querySelectorAll('.product-card'));
  const products = () => TestBed.inject(ProductStoreService).activeProducts();
  const cart = () => TestBed.inject(CartService);

  it('narrows the products while a name is typed', () => {
    const target = products()[0];
    type(target.name);
    expect(cards().length).toBe(1);
    expect(cards()[0].textContent).toContain(target.name);
  });

  it('adds the product on Enter when only one matches, then shows everything again', () => {
    const target = products()[0];
    type(target.name, true);
    expect(cart().getQuantity(target.id)).toBe(1);
    expect(cards().length).toBe(products().length);
  });

  it('adds nothing on Enter while several products match', () => {
    type('P0', true);
    expect(cards().length).toBeGreaterThan(1);
    expect(cart().cartItems().length).toBe(0);
  });

  it('adds a scanned barcode', () => {
    const target = products()[1];
    type(target.barcode, true);
    expect(cart().getQuantity(target.id)).toBe(1);
  });

  it('lets the cashier change the quantity on the product card', () => {
    const target = products()[0];
    const press = (name: string) => {
      root
        .querySelector<HTMLButtonElement>(`.product-card [aria-label="${name} ${target.name}"]`)!
        .click();
      fixture.detectChanges();
    };
    press('เพิ่ม');
    press('เพิ่ม');
    expect(cards()[0].querySelector('.product-card__qty')?.textContent).toContain('2');
    press('ลด');
    expect(cart().getQuantity(target.id)).toBe(1);
  });
});
