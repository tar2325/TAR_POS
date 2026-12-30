import { A11yModule } from '@angular/cdk/a11y';
import { Component, computed, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatIconModule } from '@angular/material/icon';
import { NavigationEnd, Router, RouterLink, RouterLinkActive } from '@angular/router';
import { filter } from 'rxjs';
import { NavItem } from '../../models/nav-item.model';

/** เมนูบนมือถือ: แถบล่างสำหรับหน้าที่ใช้บ่อย และแผ่นเมนูทั้งหมด */
@Component({
  selector: 'app-bottom-nav',
  imports: [A11yModule, RouterLink, RouterLinkActive, MatIconModule],
  templateUrl: './bottom-nav.component.html',
  styleUrl: './bottom-nav.component.scss',
  host: { '(document:keydown.escape)': 'open.set(false)' },
})
export class BottomNavComponent {
  readonly items = input<NavItem[]>([]);
  readonly userName = input('');
  readonly roleLabel = input('');
  readonly logout = output<void>();

  protected readonly open = signal(false);
  protected readonly home = computed(() => this.find('/dashboard'));
  protected readonly products = computed(() => this.find('/products'));
  protected readonly stock = computed(() => this.find('/inventory'));

  constructor() {
    inject(Router)
      .events.pipe(
        filter((e) => e instanceof NavigationEnd),
        takeUntilDestroyed(),
      )
      .subscribe(() => this.open.set(false));
  }

  private find(route: string): NavItem | undefined {
    return this.items().find((item) => item.route === route);
  }
}
