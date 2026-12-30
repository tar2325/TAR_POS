export interface Product {
  id: number;
  sku: string;
  barcode: string;
  name: string;
  price: number;
  costPrice?: number;
  categoryId: number;
  imageUrl?: string;
  stock: number;
  minStock: number;
  active: boolean;
}

export interface ProductPayload {
  sku: string;
  barcode: string;
  name: string;
  price: number;
  costPrice?: number;
  categoryId: number;
  imageUrl?: string;
  stock: number;
  minStock: number;
  active: boolean;
}

export interface StockAdjustDialogData {
  product: Product;
  neededQty: number;
  message: string;
}

export interface StockAdjustDialogResult {
  addedQty: number;
  newStock: number;
}

export interface ProductPageQuery {
  page: number;
  size: number;
  q?: string;
  categoryId?: number | null;
  active?: boolean | null;
  lowStock?: boolean;
}

export interface ProductPage {
  content: Product[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  first: boolean;
  last: boolean;
}
