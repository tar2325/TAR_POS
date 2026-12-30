import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '../../../core/services/auth.service';
import { CategoryStoreService } from '../../../core/services/category-store.service';
import { CategoryListComponent } from './category-list.component';

describe('CategoryListComponent', () => {
  it('shows a category added after the page opened', () => {
    TestBed.configureTestingModule({
      imports: [CategoryListComponent],
      providers: [provideRouter([]), { provide: AuthService, useValue: { hasRole: () => true } }],
    });
    const fixture = TestBed.createComponent(CategoryListComponent);
    fixture.detectChanges();
    TestBed.inject(CategoryStoreService).createCategory({
      name: 'อุปกรณ์ทำสวน',
      icon: 'home',
      sortOrder: 99,
      active: true,
    });
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('อุปกรณ์ทำสวน');
  });
});
