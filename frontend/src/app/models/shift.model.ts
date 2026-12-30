export type PaymentMethod = 'CASH' | 'TRANSFER';

export interface ShiftSummary {
  id: number;
  openedAt: string;
  closedAt: string | null;
  opening: number;
  bills: number;
  cash: number;
  transfer: number;
  expected: number;
  counted: number | null;
  difference: number | null;
}
