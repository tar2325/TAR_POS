export interface NavItem {
  label: string;
  icon: string;
  route: string;
  roles?: ('ADMIN' | 'MANAGER' | 'CASHIER')[];
  /** จำนวนที่ต้องสนใจ แสดงเป็นป้ายท้ายเมนู (0 = ไม่แสดง) */
  badge?: number;
}
