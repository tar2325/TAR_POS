# คู่มือย้ายข้อมูลจาก `htdocs` (MySQL/MariaDB) → `TAR_POS` Cloud PostgreSQL

รองรับการดึง **Full Database** จากเครื่องที่รัน `htdocs` (QuickPOS / XAMPP / MariaDB) แปลงโครงสร้างตารางและอัปโหลดขึ้น **Cloud PostgreSQL (Render / Neon / Supabase)** ของ `TAR_POS` ได้โดยไม่ต้องติดตั้ง `psql`

---

## ขั้นตอนที่ 1: Export Full Database จากเครื่อง `htdocs` ต้นทาง
1. ก๊อป 2 ไฟล์นี้ไปไว้ที่เครื่องต้นทาง:
   - `1-export-htdocs-db.bat`
   - `export-htdocs-db.ps1`
2. ดับเบิลคลิก **`1-export-htdocs-db.bat`**
   - ระบบค้นหา `mysqldump.exe` และอ่าน `.env` ของ `htdocs` อัตโนมัติ
   - ได้ไฟล์ `exports\shop_full_YYYYMMDD_HHMMSS.sql`

---

## ขั้นตอนที่ 2: แปลงและ Import ขึ้น Cloud PostgreSQL ของ `TAR_POS`
1. ก๊อปไฟล์ `.sql` ที่ได้มาไว้ที่เครื่องนี้ (แนะนำวางใน `scripts\db-sync\exports\`)
2. ลากไฟล์ `.sql` ไปปล่อยทับบน **`3-import-to-cloud-postgres.bat`** (หรือดับเบิลคลิกแล้วเลือกไฟล์)
3. ครั้งแรกให้วาง **External Database URL** ของ Cloud PostgreSQL เช่น:
   ```text
   postgresql://pos_user:xxxxx@dpg-xxxx.singapore-postgres.render.com/pos_db
   ```
   (เลือก `Y` เพื่อบันทึกไว้ใน `.env.cloud` ซึ่งอยู่ใน `.gitignore` ไม่ถูกอัปขึ้น GitHub)
4. สคริปต์จะ:
   - แปลงตาราง `htdocs` (`category`, `product`, `product_uom`, `out_of_stock`, `users`, `pos_session`, `orders`, `order_lines`, `order_payment`, `stock_move`) → ตาราง PostgreSQL ของ `TAR_POS` (`categories`, `products`, `product_barcodes`, `app_users`, `cashier_shifts`, `sale_orders`, `sale_items`, `stock_movements`)
   - แปลงรหัสผ่าน bcrypt (`$2y$` → `$2a$`) ให้ Login ด้วยบัญชีเดิมจาก `htdocs` ได้ทันที
   - รัน Flyway Migration (`V1`–`V6`) อัตโนมัติหากฐานข้อมูล Cloud ยังว่าง
   - อัปโหลดทั้งหมดใน Transaction เดียว (หากมี Error จะ Rollback ปลอดภัย 100%)

---

## ขั้นตอนที่ 3: รัน `TAR_POS` เชื่อม Cloud PostgreSQL (พร้อมใช้เครื่องพิมพ์ USB XP-58 ที่ร้าน)
- ดับเบิลคลิก **`4-start-tarpos-cloud.bat`** → Backend บนเครื่องร้านจะเชื่อม **Cloud PostgreSQL** จาก `.env.cloud` โดยตรง และยังสั่งพิมพ์ `Xprinter XP-58 (USB 0483:070B)` + เปิดลิ้นชักได้เหมือนเดิม

---

> หากต้องการ Import ลง **MariaDB Local (`127.0.0.1:3306 / shop`)** บนเครื่องนี้แทน สามารถใช้ **`2-import-htdocs-db.bat`** ได้เช่นเดิม
