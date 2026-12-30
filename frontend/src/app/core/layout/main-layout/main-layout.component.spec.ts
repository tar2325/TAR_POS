import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AUTH_STORAGE_KEY } from '../../constants/auth.constants';
import { UserRole } from '../../../models/user.model';
import { ProductStoreService } from '../../services/product-store.service';
import { MainLayoutComponent } from './main-layout.component';

@Component({ template: '' })
class BlankPageComponent {}

describe('MainLayoutComponent menu', () => {
  let fixture: ComponentFixture<MainLayoutComponent>;
  let root: HTMLElement;

  function render(role: UserRole, displayName = 'สมศรี'): void {
    localStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({
        accessToken: 't',
        refreshToken: 'r',
        user: { id: 1, username: 'somsri', displayName, role },
      }),
    );
    TestBed.configureTestingModule({
      imports: [MainLayoutComponent],
      providers: [provideRouter([{ path: '**', component: BlankPageComponent }])],
    });
    fixture = TestBed.createComponent(MainLayoutComponent);
    fixture.detectChanges();
    root = fixture.nativeElement as HTMLElement;
  }

  const labels = (selector: string) =>
    [...root.querySelectorAll(`${selector} .menu-label`)].map((el) => el.textContent?.trim());

  const openSheet = () => {
    root.querySelector<HTMLButtonElement>('app-bottom-nav .bottom-nav__more')!.click();
    fixture.detectChanges();
  };

  afterEach(() => localStorage.removeItem(AUTH_STORAGE_KEY));

  it('puts selling first in the sidebar for an admin', () => {
    render('ADMIN');
    expect(labels('app-sidebar')).toEqual([
      'ขายหน้าร้าน',
      'แดชบอร์ด',
      'สินค้า',
      'หมวดหมู่',
      'สต็อก',
      'รายงานการขาย',
      'ออกจากระบบ',
    ]);
  });

  it('hides manager pages from a cashier in the sidebar and the bottom bar', () => {
    render('CASHIER');
    expect(labels('app-sidebar')).toEqual(['ขายหน้าร้าน', 'แดชบอร์ด', 'สินค้า', 'ออกจากระบบ']);
    expect(labels('.bottom-nav')).toEqual(['หน้าหลัก', 'สินค้า', 'ขาย', 'เมนู']);
  });

  it('shows the four main destinations and the menu button in the bottom bar', () => {
    render('ADMIN');
    expect(labels('.bottom-nav')).toEqual(['หน้าหลัก', 'สินค้า', 'ขาย', 'สต็อก', 'เมนู']);
  });

  it('shows who is signed in with a Thai role name', () => {
    render('MANAGER');
    const user = root.querySelector('app-sidebar .sidebar__user')?.textContent;
    expect(user).toContain('สมศรี');
    expect(user).toContain('ผู้จัดการ');
  });

  it('does not repeat the role when the user name already says it', () => {
    render('ADMIN', 'admin ผู้ดูแลระบบ');
    const user = root.querySelector('app-sidebar .sidebar__user')?.textContent ?? '';
    expect(user.split('ผู้ดูแลระบบ').length - 1).toBe(1);
  });

  it('shows how many products are low on stock beside the stock item', () => {
    render('ADMIN');
    const count = TestBed.inject(ProductStoreService).lowStockProducts().length;
    expect(count).toBeGreaterThan(0);
    const badge = root.querySelector('app-sidebar a[href="/inventory"] .menu-badge');
    expect(badge?.textContent).toContain(String(count));
  });

  it('collapses the sidebar from its own button', () => {
    render('ADMIN');
    root.querySelector<HTMLButtonElement>('.sidebar__toggle')!.click();
    fixture.detectChanges();
    expect(root.querySelector('.sidebar--collapsed')).not.toBeNull();
    expect(root.querySelector('.sidebar__toggle')?.getAttribute('aria-expanded')).toBe('false');
  });

  it('opens every menu item in the phone sheet', () => {
    render('ADMIN');
    expect(root.querySelector('[role="dialog"]')).toBeNull();
    openSheet();
    expect(labels('[role="dialog"]')).toEqual([
      'ขายหน้าร้าน',
      'แดชบอร์ด',
      'สินค้า',
      'หมวดหมู่',
      'สต็อก',
      'รายงานการขาย',
      'ออกจากระบบ',
    ]);
  });

  it('closes the phone sheet with Escape', () => {
    render('ADMIN');
    openSheet();
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    fixture.detectChanges();
    expect(root.querySelector('[role="dialog"]')).toBeNull();
  });

  it('closes the phone sheet after moving to another page', async () => {
    render('ADMIN');
    openSheet();
    await TestBed.inject(Router).navigateByUrl('/categories');
    fixture.detectChanges();
    expect(root.querySelector('[role="dialog"]')).toBeNull();
  });

  it('signs out from the sidebar', () => {
    render('ADMIN');
    root.querySelector<HTMLButtonElement>('.sidebar__logout')!.click();
    expect(localStorage.getItem(AUTH_STORAGE_KEY)).toBeNull();
  });
});
