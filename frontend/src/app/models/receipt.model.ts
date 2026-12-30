import { CartItem, CartSummary } from './cart-item.model';
import { PaymentMethod } from './shift.model';

export interface ReceiptData {
  receiptNo: string;
  createdAt: Date;
  cashierName: string;
  shiftId?: number;
  paymentMethod?: PaymentMethod;
  receivedAmount?: number;
  changeAmount?: number;
  items: CartItem[];
  summary: CartSummary;
}
