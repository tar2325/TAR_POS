import { Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { MatIconModule } from '@angular/material/icon';
import { CategoryStoreService } from '../../../core/services/category-store.service';
import { ProductStoreService } from '../../../core/services/product-store.service';
import { Category } from '../../../models/category.model';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '../../../shared/components/empty-state/empty-state.component';
import { AuthService } from '../../../core/services/auth.service';

@Component({
  selector: 'app-category-list',
  imports: [RouterLink, PageHeaderComponent, EmptyStateComponent, MatIconModule],
  templateUrl: './category-list.component.html',
  styleUrl: './category-list.component.scss',
})
export class CategoryListComponent {
  private readonly categoryStore = inject(CategoryStoreService);
  private readonly productStore = inject(ProductStoreService);
  private readonly authService = inject(AuthService);

  protected readonly categories = computed(() => this.categoryStore.getCategories());
  protected readonly canEdit = computed(() => this.authService.hasRole(['ADMIN', 'MANAGER']));

  productCount(categoryId: number): number {
    return this.productStore.countByCategoryId(categoryId);
  }

  deleteCategory(category: Category): void {
    const count = this.productCount(category.id);
    if (count > 0) {
      alert(`ไม่สามารถลบหมวด "${category.name}" ได้ — มีสินค้า ${count} รายการ`);
      return;
    }
    if (!confirm(`ลบหมวดหมู่ "${category.name}"?`)) {
      return;
    }
    this.categoryStore.deleteCategory(category.id);
  }
}
