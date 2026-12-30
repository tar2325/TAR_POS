export interface SaleItem {
  productId: number;
  productName: string;
  sku: string;
  barcode: string;
  categoryName?: string;
  quantity: number;
  costPrice: number;
  price: number;
  lineCost: number;
  lineTotal: number;
  lineProfit: number;
  marginPercent: number;
}

export interface SaleOrder {
  id: string;
  shiftId?: number;
  receiptNo: string;
  createdAt: string; // ISO string
  cashierName: string;
  paymentMethod?: string;
  receivedAmount?: number;
  changeAmount?: number;
  items: SaleItem[];
  itemCount: number;
  subtotal: number;
  discount: number;
  tax: number;
  total: number;
  totalCost: number;
  grossProfit: number;
  profitMarginPercent: number;
  refunded?: boolean;
  refundedAt?: string | null;
  refundedBy?: string | null;
}

export interface ProductSalesSummary {
  productId: number;
  productName: string;
  sku: string;
  barcode: string;
  categoryName?: string;
  quantitySold: number;
  totalSales: number;
  totalCost: number;
  grossProfit: number;
  profitMarginPercent: number;
}

export interface DailySalesSummary {
  date: string; // YYYY-MM-DD or period label
  orderCount: number;
  totalItemsSold: number;
  totalRevenue: number;
  totalCost: number;
  grossProfit: number;
  profitMarginPercent: number;
  products: ProductSalesSummary[];
  orders: SaleOrder[];
}

export type ReportPeriod = 'today' | 'yesterday' | 'last7days' | 'last30days' | 'custom';
