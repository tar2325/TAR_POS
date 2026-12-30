# สรุป Flow การทำงานของโปรเจค `htdocs` (QuickPOS v2) และการปรับใช้กับ `TAR_POS`

เอกสารนี้สรุปสถาปัตยกรรมและ Flow การทำงานทั้งหมดของโปรเจคใน `d:\pos\htdocs` (QuickPOS v2: Angular Frontend + Laravel `qp2backend` + MySQL `shop.sql`) พร้อมการวิเคราะห์ช่องว่างและแนวทางการปรับ Flow มาใช้ใน `d:\pos\TAR_POS` (Angular Frontend + Spring Boot Backend + PostgreSQL)

---

## 1. ภาพรวมสถาปัตยกรรมของ `htdocs` (QuickPOS v2)

| ส่วนประกอบ | ตำแหน่งใน `htdocs` | เทคโนโลยี | หน้าที่หลัก |
| :--- | :--- | :--- | :--- |
| **Frontend (POS UI)** | `htdocs/shop/` | Angular (Compiled SPA) | หน้าขายหน้าร้าน (POS), จัดการสินค้า, สต็อก, รายงาน, พิมพ์ใบเสร็จ |
| **Backend API** | `htdocs/shop/qp2backend/` | Laravel (PHP) + JWT Auth | REST API จัดการ Auth, กะการขาย (Session), บิลขาย, คืนบิล, สต็อก, PO, Dashboard |
| **Database** | `htdocs/shop.sql` | MySQL / MariaDB | ตาราง `users`, `pos_session`, `orders`, `order_lines`, `order_payment`, `product`, `stock_move`, `stock_adjustment`, `purchase_order`, `member`, `metadata` |

---

## 2. ระบบยืนยันตัวตนและสิทธิ์ผู้ใช้ (Authentication & RBAC)

- **เข้าสู่ระบบ**: `POST /api/auth/login` รับ `username` + `password` → คืน JWT Bearer Token (`access_token`) พร้อมข้อมูลผู้ใช้และสิทธิ์ (`permission`)
- **ลำดับชั้นสิทธิ์ (`UserRole` Middleware)**:
  1. `cashier` (ระดับ 1): เปิด/ปิดกะ, เช็คบิลในกะ, ขายหน้าร้าน, คืนบิล, ดูข้อมูลสินค้า/สมาชิก
  2. `manager` (ระดับ 2): ทำทุกอย่างของ `cashier` + จัดการสต็อก, ปรับสต็อก, ซัพพลายเออร์, ใบสั่งซื้อ (PO), วิธีชำระเงิน, ดู Dashboard/รายงานทั้งหมด
  3. `owner` (ระดับ 3): ทำทุกอย่างของ `manager` + จัดการพนักงาน (User), ลบสินค้า, ตั้งค่า Pricelist, Backup/Clear ฐานข้อมูล

---

## 3. Flow หลักการทำงานหน้าร้าน (End-to-End POS Flow)

```mermaid
flowchart TD
    A["1. เข้าสู่ระบบ (POST /api/auth/login)"] --> B["2. เข้าหน้าขาย POS & เช็คสถานะกะ (GET /api/session/check)"]
    B --> C{"มีกะที่เปิดอยู่หรือไม่?"}
    C -- "ยังไม่มี (active = 0)" --> D["3. บังคับเปิดกะ (POST /api/session/open)\nระบุยอดเงินทอนเปิดกะ (open_cash_amount)"]
    D --> E["4. หน้าจอขายสินค้าพร้อมใช้งาน"]
    C -- "มีกะเปิดอยู่แล้ว (active = 1)" --> E

    E --> F["5. เลือกสินค้าจากหมวดหมู่ / ปักหมุด / สแกนบาร์โค้ด\nเพิ่มลงตะกร้า"]
    F --> G["6. กดชำระเงิน -> เปิดหน้าต่างชำระเงิน\nเลือกวิธีชำระ (เงินสด / โอนเงิน / เครดิต)\nรับเงิน & คำนวณเงินทอน"]
    G --> H["7. ยืนยันชำระเงิน (POST /api/sale/pay)\nTransaction: เช็คกะเปิด -> เช็คราคา/สต็อก ->\nบันทึก orders/order_lines/order_payment ->\nตัด product.stock_qty + บันทึก stock_move"]
    H --> I{"บันทึกสำเร็จ?"}
    I -- "ไม่สำเร็จ" --> J["Rollback & แจ้งข้อผิดพลาด\n(ไม่ล้างตะกร้า)"]
    I -- "สำเร็จ" --> K["8. ล้างตะกร้า & แสดงใบเสร็จรับเงิน\n(พร้อมสั่งพิมพ์ใบเสร็จ)"]
    K --> E

    E --> L["9. ดูประวัติบิลในกะ / คืนบิล\n(GET /api/session/check/allbill)"]
    L --> M["คืนสินค้า/คืนบิล (POST /api/sale/refund/:id)\nเช็คกะเปิด + กันคืนซ้ำ ->\nคืน stock_qty + บันทึก stock_move"]
    M --> E

    E --> N["10. ปิดกะการขาย (POST /api/session/close)\nสรุปยอดเงินสด/โอน -> กรอกเงินสดที่นับได้ (close_cash_amount)\nคำนวณส่วนต่าง (ขาด/เกิน) -> ปิดกะ (active = 0)"]
```

### รายละเอียดแต่ละขั้นตอนใน `htdocs`

#### ขั้นตอนที่ 1: ระบบเปิด-ปิดกะการขาย (`sessionController.php`)
- **เช็คสถานะกะ (`GET /api/session/check`)**: ตรวจสอบตาราง `pos_session` ของผู้ใช้ปัจจุบันที่ `active = 1` และ `close_datetime IS NULL`
- **เปิดกะ (`POST /api/session/open`)**:
  - รับ `open_cash_amount` (>= 0)
  - สร้างรหัสกะ (เช่น `2026/1`), บันทึก `open_datetime`, `open_cash_amount`, `active = 1`
  - ป้องกันไม่ให้พนักงานคนเดิมเปิดกะซ้อนกัน
- **สรุปยอดในกะปัจจุบัน (`GET /api/session/check/allbill`)**:
  - ดึงข้อมูลกะที่เปิดอยู่, สรุปยอดขายรวม, VAT, เงินทอน, รายการสินค้าที่ขายได้ และยอดแยกตามช่องทางชำระเงิน
- **ปิดกะ (`POST /api/session/close`)**:
  - รับ `close_cash_amount` (เงินสดที่นับได้จริงในลิ้นชัก)
  - อัปเดต `close_datetime`, `close_cash_amount`, `active = 0`
  - สรุปยอดขายแยกตามช่องทางชำระเงิน และคำนวณยอดเงินสดคาดหวังเทียบยอดนับจริง (ใน `htdocs` มีการส่งแจ้งเตือน Telegram และแจ้งเตือนสินค้าใกล้หมดสต็อกเพิ่มเติมด้วย)

#### ขั้นตอนที่ 2: การชำระเงินและบันทึกบิล (`OrderController::pay`)
1. **ตรวจสอบก่อนบันทึก**:
   - ต้องมีกะที่เปิดอยู่ (`pos_session.active = 1`) หากไม่เปิดกะจะถูกบล็อก
   - ตรวจสอบรายการสินค้า (`order_lines`), ราคาสินค้า/UOM/Pricelist และยอดชำระ (`order_payment`)
2. **คำนวณและบันทึกใน Database Transaction**:
   - สร้างเลขบิล (`order_number`, `session_receipt_number`, `year_receipt_number`)
   - คำนวณ `subtotal`, `vat` (รองรับ VAT ใน/นอก), `total`, `total_cost`, `total_margin`, `price_change` (เงินทอน)
   - บันทึกลง `orders`, `order_lines`, `order_payment`
   - ตัดสต็อกสินค้า (`product.stock_qty`) และบันทึกประวัติการเคลื่อนไหวสต็อกลง `stock_move` (ค่าติดลบ)
   - หากมีสมาชิก (`member_id`): อัปเดตแต้มสะสม (`point`) หรือยอดหนี้ (`debt`)
3. **ผลลัพธ์**: คืน `order_id` เพื่อให้หน้าเว็บดึงข้อมูลใบเสร็จมาแสดงและพิมพ์

#### ขั้นตอนที่ 3: การคืนบิล / คืนสินค้า (`OrderController::refund`)
1. ตรวจสอบว่าพนักงานต้องมีกะที่เปิดอยู่ (`pos_session.active = 1`)
2. ตรวจสอบว่าบิลเดิมยังไม่เคยถูกคืน (`originalOrder.type != 0`) หากคืนไปแล้วให้แจ้ง `"บิลนี้ถูกคืนไปแล้ว"`
3. อัปเดตสถานะบิลเดิมเป็นคืนแล้ว (`type = 0`)
4. คืนสต็อกสินค้ากลับเข้าคลัง (`product.stock_qty += qty`) พร้อมบันทึก `stock_move` (ค่าเป็นบวก)
5. ปรับยอดขาย/ยอดเงินคืนในกะให้หักลบออกอย่างถูกต้อง

---

## 4. Flow หลังบ้าน (Back-Office Flows) ใน `htdocs`

| โมดูล | Endpoints หลัก | Flow การทำงาน |
| :--- | :--- | :--- |
| **สินค้า & หมวดหมู่** | `/api/product/*`, `/api/category/*`, `/api/pospin/*` | เพิ่ม/แก้ไข/ลบสินค้า, ค้นหาด้วยบาร์โค้ด/ชื่อ/หมวดหมู่, Import Excel, ปักหมุดสินค้าขายดี |
| **รับสินค้าเข้า (PO)** | `/api/purchaseorder/*`, `/api/supplier/*` | สร้างใบสั่งซื้อ (Draft `status=0`) → ยืนยันรับของ (`save`, `status=1`) → เพิ่มสต็อก + คำนวณต้นทุนเฉลี่ย + บันทึก `stock_move` |
| **ปรับสต็อก (Stock Adjustment)** | `/api/stock/adjustment`, `/api/stock/addedit`, `/api/stock/save` | บันทึกใบตรวจนับ (Draft `type=0`) → ยืนยันปรับยอด (`save`, `type=1`) → อัปเดต `stock_qty` ตามยอดจริง + บันทึก `stock_move` |
| **รายงาน & Dashboard** | `/api/dashboard/*`, `/api/bill/*` | ดูยอดขายรายวัน/รายเดือน, กำไร (Margin), สินค้าขายดี, สรุปรายกะ (`session`), สินค้าใกล้หมด (`outofstock`) |

---

## 5. เปรียบเทียบ Flow: `htdocs` vs `TAR_POS` และสิ่งที่ปรับปรุงใน `TAR_POS`

จากการตรวจสอบโค้ดของ `TAR_POS` (ก่อนปรับปรุง) พบว่า Backend มีโครงสร้างกะ (`ShiftController`/`ShiftService`) และ `SaleService` ที่บังคับเปิดกะและรองรับ `CASH`/`TRANSFER` อยู่แล้ว แต่ **Frontend ยังไม่ได้เชื่อม Flow เข้ากับ Backend** และยังขาดระบบ **คืนบิล (Refund)**:

| หัวข้อ Flow | `htdocs` (QuickPOS v2) | `TAR_POS` (ก่อนปรับ) | การปรับปรุงใน `TAR_POS` |
| :--- | :--- | :--- | :--- |
| **1. เช็คกะ & บังคับเปิดกะก่อนขาย** | มี (`GET /session/check` → `POST /session/open`) | Backend มี `/shifts` แต่ Frontend ไม่มี UI เปิดกะ และไม่ส่ง `shiftId` | เพิ่ม `ShiftStoreService`, `ShiftDialogComponent`, แถบสถานะกะ และ Shift Gate หน้า POS |
| **2. หน้าต่างรับชำระเงิน (Payment Dialog)** | เลือกวิธีชำระ (เงินสด/โอน) → กรอกเงินรับ → คำนวณเงินทอน | กดชำระเงินแล้วเปิดใบเสร็จทันที ไม่เลือกวิธีชำระ/ไม่คำนวณเงินทอน | เพิ่ม `PaymentDialogComponent` รองรับ `CASH` (ปุ่มเงินด่วน + เงินทอน) และ `TRANSFER` |
| **3. ลำดับการบันทึกขาย (Atomic Checkout)** | ส่ง API บันทึกบิลก่อน → สำเร็จค่อยล้างตะกร้าและเปิดใบเสร็จ | เปิดใบเสร็จก่อนแล้วค่อยส่ง API แบบ fire-and-forget ตอนปิด dialog | ปรับให้เรียก `POST /sales` (ส่ง `shiftId`, `paymentMethod`, `receivedAmount`, `changeAmount`) ก่อนสำเร็จจึงล้างตะกร้าและแสดงใบเสร็จ |
| **4. ใบเสร็จรับเงิน** | แสดงวิธีชำระ เงินที่รับ และเงินทอน | แสดงเฉพาะยอดสุทธิ | อัปเดต `ReceiptDialogComponent` และ Print Template ให้แสดงวิธีชำระ, เงินรับ, เงินทอน |
| **5. ดูบิลในกะ & คืนบิล (Refund)** | มี (`GET /session/check/allbill`, `POST /sale/refund/:id`) | ยังไม่มีทั้ง Backend และ Frontend | เพิ่ม `POST /sales/{receiptNo}/refund`, `GET /sales/shift/{shiftId}`, `StockMovementType.REFUND`, `V5__sale_refund.sql` และ `ShiftBillsDialogComponent` |
| **6. ปิดกะการขาย (Close Shift)** | สรุปยอดเงินสด/โอน → กรอกเงินนับจริง → แสดงส่วนต่าง | Backend มี `POST /shifts/{id}/close` แต่ Frontend ไม่มี UI | เพิ่มโหมดปิดกะใน `ShiftDialogComponent` แสดงยอดเปิดกะ, บิล, เงินสด, โอน, คาดหวัง และคำนวณขาด/เกินแบบ Real-time |
