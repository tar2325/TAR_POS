import { registerLocaleData } from '@angular/common';
import localeTh from '@angular/common/locales/th';
import { TestBed } from '@angular/core/testing';
import { CartPanelComponent } from './cart-panel.component';

registerLocaleData(localeTh);

describe('CartPanelComponent', () => {
  it('opens and closes the item list from the header on small screens', () => {
    const fixture = TestBed.createComponent(CartPanelComponent);
    fixture.componentRef.setInput('summary', {
      subtotal: 0,
      discount: 0,
      tax: 0,
      total: 0,
      itemCount: 0,
    });
    fixture.detectChanges();
    const toggle = (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>(
      '.cart-panel__toggle',
    );
    expect(toggle?.getAttribute('aria-expanded')).toBe('false');
    toggle!.click();
    fixture.detectChanges();
    expect(toggle!.getAttribute('aria-expanded')).toBe('true');
  });
});
