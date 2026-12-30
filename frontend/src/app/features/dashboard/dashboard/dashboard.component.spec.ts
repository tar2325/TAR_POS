import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '../../../core/services/auth.service';
import { ProductStoreService } from '../../../core/services/product-store.service';
import { UserRole } from '../../../models/user.model';
import { DashboardComponent } from './dashboard.component';

describe('DashboardComponent', () => {
  function render(role: UserRole): HTMLElement {
    TestBed.configureTestingModule({
      imports: [DashboardComponent],
      providers: [
        provideRouter([]),
        {
          provide: AuthService,
          useValue: {
            currentUser: () => ({ role }),
            hasRole: (roles: UserRole[]) => roles.includes(role),
          },
        },
      ],
    });
    const fixture = TestBed.createComponent(DashboardComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('names the products that need restocking', () => {
    const root = render('ADMIN');
    const low = TestBed.inject(ProductStoreService).lowStockProducts();
    expect(low.length).toBeGreaterThan(0);
    expect(root.querySelector('.restock')?.textContent).toContain(low[0].name);
  });

  it('shows cost and profit to an admin', () => {
    expect(render('ADMIN').textContent).toContain('กำไรขั้นต้น');
  });

  it('keeps cost, profit and stock actions away from a cashier', () => {
    const root = render('CASHIER');
    expect(root.textContent).not.toContain('กำไร');
    expect(root.textContent).not.toContain('ต้นทุน');
    expect(root.querySelector('.restock button, .restock a')).toBeNull();
  });
});
