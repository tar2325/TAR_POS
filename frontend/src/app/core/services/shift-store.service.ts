import { Injectable, computed, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, catchError, map, of, tap, throwError } from 'rxjs';
import { environment } from '../../../environments/environment';
import { ShiftSummary } from '../../models/shift.model';

const SHIFT_STORAGE_KEY = 'pos_current_shift';

@Injectable({ providedIn: 'root' })
export class ShiftStoreService {
  private readonly http = inject(HttpClient, { optional: true });

  private readonly shiftsSignal = signal<ShiftSummary[]>(this.loadLocalShifts());
  private readonly loadingSignal = signal(false);

  readonly shifts = this.shiftsSignal.asReadonly();
  readonly loading = this.loadingSignal.asReadonly();
  readonly currentShift = computed<ShiftSummary | null>(
    () => this.shiftsSignal().find((s) => s.closedAt === null) ?? null,
  );
  readonly isOpen = computed(() => this.currentShift() !== null);

  loadShifts(): Observable<ShiftSummary[]> {
    if (!this.http) {
      return of(this.shiftsSignal());
    }
    this.loadingSignal.set(true);
    return this.http.get<ShiftSummary[]>(`${environment.apiUrl}/shifts`).pipe(
      tap((list) => {
        const normalized = Array.isArray(list) ? list : [];
        this.shiftsSignal.set(normalized);
        this.persistLocalShifts(normalized);
        this.loadingSignal.set(false);
      }),
      catchError((err) => {
        this.loadingSignal.set(false);
        console.warn('Failed to load shifts from API, using local state:', err?.message || err);
        return of(this.shiftsSignal());
      }),
    );
  }

  openShift(amount: number): Observable<ShiftSummary> {
    const cleanAmount = Math.max(0, Math.round(amount * 100) / 100);
    if (!this.http) {
      const localShift = this.createLocalShift(cleanAmount);
      return of(localShift);
    }
    return this.http.post<ShiftSummary>(`${environment.apiUrl}/shifts`, { amount: cleanAmount }).pipe(
      tap((opened) => {
        this.shiftsSignal.update((list) => {
          const updated = [opened, ...list.filter((s) => s.id !== opened.id)];
          this.persistLocalShifts(updated);
          return updated;
        });
      }),
      catchError((err) => {
        if (err?.status === 0 && !environment.production) {
          return of(this.createLocalShift(cleanAmount));
        }
        return throwError(() => err);
      }),
    );
  }

  closeShift(shiftId: number, countedAmount: number): Observable<ShiftSummary> {
    const cleanAmount = Math.max(0, Math.round(countedAmount * 100) / 100);
    if (!this.http) {
      return of(this.closeLocalShift(shiftId, cleanAmount));
    }
    return this.http
      .post<ShiftSummary>(`${environment.apiUrl}/shifts/${shiftId}/close`, { amount: cleanAmount })
      .pipe(
        tap((closed) => {
          this.shiftsSignal.update((list) => {
            const updated = list.map((s) => (s.id === closed.id ? closed : s));
            this.persistLocalShifts(updated);
            return updated;
          });
        }),
        catchError((err) => {
          if (err?.status === 0 && !environment.production) {
            return of(this.closeLocalShift(shiftId, cleanAmount));
          }
          return throwError(() => err);
        }),
      );
  }

  /** Updates local shift figures optimistically when offline/mock mode is used. */
  recordLocalSale(paymentMethod: 'CASH' | 'TRANSFER', total: number, isRefund = false): void {
    const sign = isRefund ? -1 : 1;
    this.shiftsSignal.update((list) => {
      const updated = list.map((s) => {
        if (s.closedAt !== null) return s;
        const cash = Math.max(0, s.cash + (paymentMethod === 'CASH' ? sign * total : 0));
        const transfer = Math.max(0, s.transfer + (paymentMethod === 'TRANSFER' ? sign * total : 0));
        const bills = Math.max(0, s.bills + sign);
        return {
          ...s,
          bills,
          cash: Math.round(cash * 100) / 100,
          transfer: Math.round(transfer * 100) / 100,
          expected: Math.round((s.opening + cash) * 100) / 100,
        };
      });
      this.persistLocalShifts(updated);
      return updated;
    });
  }

  private createLocalShift(opening: number): ShiftSummary {
    const shift: ShiftSummary = {
      id: Date.now(),
      openedAt: new Date().toISOString(),
      closedAt: null,
      opening,
      bills: 0,
      cash: 0,
      transfer: 0,
      expected: opening,
      counted: null,
      difference: null,
    };
    this.shiftsSignal.update((list) => {
      const updated = [shift, ...list];
      this.persistLocalShifts(updated);
      return updated;
    });
    return shift;
  }

  private closeLocalShift(shiftId: number, counted: number): ShiftSummary {
    let closedSummary: ShiftSummary | null = null;
    this.shiftsSignal.update((list) => {
      const updated = list.map((s) => {
        if (s.id !== shiftId) return s;
        closedSummary = {
          ...s,
          closedAt: new Date().toISOString(),
          counted,
          difference: Math.round((counted - s.expected) * 100) / 100,
        };
        return closedSummary;
      });
      this.persistLocalShifts(updated);
      return updated;
    });
    return closedSummary!;
  }

  private loadLocalShifts(): ShiftSummary[] {
    if (typeof window === 'undefined') return [];
    try {
      const raw = localStorage.getItem(SHIFT_STORAGE_KEY);
      return raw ? (JSON.parse(raw) as ShiftSummary[]) : [];
    } catch {
      return [];
    }
  }

  private persistLocalShifts(shifts: ShiftSummary[]): void {
    if (typeof window === 'undefined') return;
    try {
      localStorage.setItem(SHIFT_STORAGE_KEY, JSON.stringify(shifts.slice(0, 10)));
    } catch {
      // ignore storage quota errors
    }
  }
}
