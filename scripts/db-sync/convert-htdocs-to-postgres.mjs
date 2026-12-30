#!/usr/bin/env node
/**
 * Converts a MySQL/MariaDB dump from htdocs (QuickPOS `shop` database)
 * into a clean, constraint-safe PostgreSQL SQL script for TAR_POS (V1-V6 schema).
 *
 * Usage:
 *   node convert-htdocs-to-postgres.mjs <input-htdocs.sql> [output-postgres.sql]
 */
import fs from 'node:fs';
import path from 'node:path';

const inputPath = process.argv[2];
if (!inputPath) {
  console.error('Usage: node convert-htdocs-to-postgres.mjs <input-htdocs.sql> [output-postgres.sql]');
  process.exit(1);
}

const resolvedInput = path.resolve(inputPath);
if (!fs.existsSync(resolvedInput)) {
  console.error(`Input SQL file not found: ${resolvedInput}`);
  process.exit(1);
}

const defaultOut = path.join(
  path.dirname(resolvedInput),
  `${path.basename(resolvedInput, path.extname(resolvedInput))}_postgres.sql`,
);
const outputPath = path.resolve(process.argv[3] || defaultOut);

const sqlText = fs.readFileSync(resolvedInput, 'utf8');

// ---------------------------------------------------------------------------
// 1. Parse CREATE TABLE column order (so column order variations never break)
// ---------------------------------------------------------------------------
const tableColumns = new Map();

function parseCreateTables(sql) {
  const createRe = /CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?`?([a-zA-Z0-9_]+)`?\s*\(([\s\S]*?)\)\s*ENGINE=/gi;
  let m;
  while ((m = createRe.exec(sql)) !== null) {
    const tbl = m[1].toLowerCase();
    const body = m[2];
    const cols = [];
    for (const rawLine of body.split(/\r?\n/)) {
      const line = rawLine.trim();
      if (!line || /^(PRIMARY|UNIQUE|KEY|CONSTRAINT|FULLTEXT|SPATIAL|INDEX|\))/i.test(line)) continue;
      const colMatch = line.match(/^`([a-zA-Z0-9_]+)`\s+/);
      if (colMatch) cols.push(colMatch[1].toLowerCase());
    }
    if (cols.length > 0) tableColumns.set(tbl, cols);
  }
}

// Fallback schemas matching standard htdocs shop.sql if CREATE TABLE is absent
const FALLBACK_COLS = {
  category: ['category_id', 'category_name', 'sequence', 'active', 'updated_at', 'created_at'],
  product: ['product_id', 'product_name', 'price', 'type', 'barcode', 'is_vat', 'category_id', 'image', 'stock_qty', 'current_average_cost', 'active', 'updated_at', 'created_at', 'is_scale'],
  product_uom: ['product_uom_id', 'product_uom_name', 'product_id', 'multiple_qty', 'price', 'barcode', 'active', 'updated_at'],
  out_of_stock: ['out_of_stock_id', 'product_id', 'out_of_stock_qty', 'updated_at', 'active'],
  users: ['id', 'name', 'email', 'email_verified_at', 'username', 'password', 'remember_token', 'created_at', 'updated_at', 'last_name', 'phone_number', 'permission', 'active', 'order_index'],
  pos_session: ['pos_session_id', 'pos_session_name', 'user_id', 'open_datetime', 'close_datetime', 'open_cash_amount', 'close_cash_amount', 'active', 'updated_at'],
  orders: ['order_id', 'order_number', 'subtotal', 'vat', 'total', 'total_payment', 'total_recive', 'total_margin', 'price_change', 'user_id', 'member_id', 'pos_session_id', 'created_datetime', 'is_vat', 'type', 'active', 'pricelist_id', 'updated_at', 'payment_amount', 'session_receipt_number', 'year_receipt_number'],
  order_lines: ['order_line_id', 'product_id', 'order_id', 'product_uom_id', 'price', 'vat', 'margin', 'total_vat', 'total_margin', 'subtotal', 'total', 'qty', 'active', 'is_edit', 'updated_at', 'promotion_id', 'note', 'total_cost'],
  order_payment: ['order_payment_id', 'payment_id', 'order_id', 'amount', 'active'],
  stock_move: ['stock_move_id', 'product_id', 'ref_type', 'ref_id', 'qty', 'create_datetime', 'updated_at', 'active'],
};

parseCreateTables(sqlText);

// ---------------------------------------------------------------------------
// 2. Streaming MySQL INSERT parser (handles quotes, escapes, multi-row VALUES)
// ---------------------------------------------------------------------------
const TARGET_TABLES = new Set(Object.keys(FALLBACK_COLS));
const tableRows = new Map([...TARGET_TABLES].map((t) => [t, []]));

function parseInserts(sql) {
  const len = sql.length;
  let i = 0;

  while (i < len) {
    const idx = sql.indexOf('INSERT INTO ', i);
    if (idx === -1) break;
    i = idx + 12;

    // Skip whitespace & read table name
    while (i < len && /\s/.test(sql[i])) i++;
    let tbl = '';
    if (sql[i] === '`') {
      i++;
      const endTick = sql.indexOf('`', i);
      tbl = sql.slice(i, endTick).toLowerCase();
      i = endTick + 1;
    } else {
      const start = i;
      while (i < len && /[a-zA-Z0-9_]/.test(sql[i])) i++;
      tbl = sql.slice(start, i).toLowerCase();
    }

    // Optional column list before VALUES
    while (i < len && /\s/.test(sql[i])) i++;
    let explicitCols = null;
    if (sql[i] === '(') {
      const closeParen = sql.indexOf(')', i);
      explicitCols = sql
        .slice(i + 1, closeParen)
        .split(',')
        .map((c) => c.trim().replace(/^`|`$/g, '').toLowerCase());
      i = closeParen + 1;
    }

    // Find VALUES keyword
    const valIdx = sql.indexOf('VALUES', i);
    if (valIdx === -1) break;
    i = valIdx + 6;

    const want = TARGET_TABLES.has(tbl);
    const cols = explicitCols || tableColumns.get(tbl) || FALLBACK_COLS[tbl] || [];

    // Parse tuples until statement terminator ';'
    while (i < len) {
      while (i < len && /[\s,]/.test(sql[i])) i++;
      if (sql[i] === ';') {
        i++;
        break;
      }
      if (sql[i] !== '(') {
        // Unexpected token; advance to next ';'
        const semi = sql.indexOf(';', i);
        i = semi === -1 ? len : semi + 1;
        break;
      }
      i++; // skip '('
      const values = [];
      while (i < len) {
        while (i < len && /\s/.test(sql[i])) i++;
        if (sql[i] === "'") {
          i++;
          let str = '';
          while (i < len) {
            const ch = sql[i];
            if (ch === '\\' && i + 1 < len) {
              const nxt = sql[i + 1];
              if (nxt === 'n') str += '\n';
              else if (nxt === 'r') str += '\r';
              else if (nxt === 't') str += '\t';
              else if (nxt === '0') str += '';
              else str += nxt;
              i += 2;
              continue;
            }
            if (ch === "'") {
              if (sql[i + 1] === "'") {
                str += "'";
                i += 2;
                continue;
              }
              i++;
              break;
            }
            str += ch;
            i++;
          }
          values.push(str);
        } else {
          const start = i;
          while (i < len && sql[i] !== ',' && sql[i] !== ')') i++;
          const raw = sql.slice(start, i).trim();
          if (raw.toUpperCase() === 'NULL' || raw === '') values.push(null);
          else values.push(raw);
        }
        while (i < len && /\s/.test(sql[i])) i++;
        if (sql[i] === ',') {
          i++;
          continue;
        }
        if (sql[i] === ')') {
          i++;
          break;
        }
      }

      if (want) {
        const obj = {};
        for (let c = 0; c < cols.length; c++) {
          obj[cols[c]] = c < values.length ? values[c] : null;
        }
        tableRows.get(tbl).push(obj);
      }
    }
  }
}

parseInserts(sqlText);

// ---------------------------------------------------------------------------
// 3. Helpers for PostgreSQL SQL formatting & constraint clamping
// ---------------------------------------------------------------------------
const pgStr = (v) => (v == null ? 'NULL' : `'${String(v).replace(/'/g, "''")}'`);
const pgBool = (v) => (v ? 'TRUE' : 'FALSE');
const num = (v, def = 0) => {
  const n = Number(v);
  return Number.isFinite(n) ? n : def;
};
const money = (v, min = 0) => Math.max(min, Math.round(num(v, 0) * 100) / 100).toFixed(2);
const clampPct = (v) => Math.max(-999.99, Math.min(999.99, Math.round(num(v, 0) * 100) / 100)).toFixed(2);
const trunc = (v, max) => (v == null ? null : String(v).trim().slice(0, max));
const pgTs = (v) => {
  if (!v || String(v).startsWith('0000-00-00')) return 'now()';
  return pgStr(String(v).trim());
};

function inferIcon(name) {
  const n = (name || '').toLowerCase();
  if (/เครื่องดื่ม|น้ำ|กาแฟ|ชา/.test(n)) return 'local_cafe';
  if (/เบเกอรี่|ขนมปัง/.test(n)) return 'bakery_dining';
  if (/ขนม/.test(n)) return 'cookie';
  if (/อาหาร|มาม่า|ข้าว/.test(n)) return 'ramen_dining';
  if (/สด|ไข่|นม/.test(n)) return 'egg_alt';
  if (/ส่วนตัว|สบู่/.test(n)) return 'soap';
  if (/บ้าน|ทำความสะอาด/.test(n)) return 'cleaning_services';
  return 'apps';
}

function mapRole(perm) {
  const p = (perm || '').trim().toLowerCase();
  if (p === 'owner' || p === 'admin') return 'ADMIN';
  if (p === 'manager' || p === 'test') return 'MANAGER';
  return 'CASHIER';
}

function ean13(seedNum) {
  const body = String(Math.abs(seedNum)).padStart(9, '0').slice(-9);
  const first12 = `200${body}`;
  let sum = 0;
  for (let i = 0; i < 12; i++) sum += Number(first12[i]) * (i % 2 === 0 ? 1 : 3);
  return first12 + String((10 - (sum % 10)) % 10);
}

// ---------------------------------------------------------------------------
// 4. Transform rows -> PostgreSQL statements
// ---------------------------------------------------------------------------
const out = [];
out.push('-- Auto-generated PostgreSQL migration script from htdocs (QuickPOS) dump');
out.push(`-- Source: ${path.basename(resolvedInput)}`);
out.push(`-- Generated: ${new Date().toISOString()}`);
out.push('BEGIN;');
out.push('');
out.push('TRUNCATE TABLE sale_items, sale_orders, stock_movements, product_barcodes, products, categories, cashier_shifts RESTART IDENTITY CASCADE;');
out.push('');

// --- A. Categories ---
const rawCats = tableRows.get('category');
const usedCatNames = new Set();
const validCatIds = new Set();
let maxCatId = 0;

for (const c of rawCats) {
  const id = Math.trunc(num(c.category_id));
  if (id <= 0) continue;
  let name = trunc(c.category_name || `หมวดหมู่ ${id}`, 95);
  if (usedCatNames.has(name.toLowerCase())) name = trunc(`${name} (${id})`, 100);
  usedCatNames.add(name.toLowerCase());
  validCatIds.add(id);
  if (id > maxCatId) maxCatId = id;
  const active = num(c.active, 1) === 1;
  const sortOrder = Math.trunc(num(c.sequence, 0));
  out.push(
    `INSERT INTO categories (id, name, icon, active, sort_order) VALUES (${id}, ${pgStr(name)}, ${pgStr(inferIcon(name))}, ${pgBool(active)}, ${sortOrder});`,
  );
}

// Always ensure a fallback category for uncategorized products
const fallbackCatId = maxCatId + 1;
let fallbackName = 'ทั่วไป';
if (usedCatNames.has(fallbackName.toLowerCase())) fallbackName = `ทั่วไป (${fallbackCatId})`;
usedCatNames.add(fallbackName.toLowerCase());
validCatIds.add(fallbackCatId);
out.push(
  `INSERT INTO categories (id, name, icon, active, sort_order) VALUES (${fallbackCatId}, ${pgStr(fallbackName)}, 'apps', TRUE, 999);`,
);
out.push('');

// --- B. Users (upsert into app_users) ---
const rawUsers = tableRows.get('users');
const userIdToUsername = new Map();
const userIdToDisplay = new Map();
let importedUsers = 0;

for (const u of rawUsers) {
  const id = Math.trunc(num(u.id));
  const username = trunc(u.username, 50);
  let hash = (u.password || '').trim();
  if (!username) continue;
  const display = trunc(`${u.name || ''} ${u.last_name || ''}`.trim() || username, 100);
  userIdToUsername.set(id, username);
  userIdToDisplay.set(id, display);
  if (!hash || hash.length < 20) continue; // skip accounts without bcrypt password
  if (hash.startsWith('$2y$')) hash = `$2a$${hash.slice(4)}`;
  const role = mapRole(u.permission);
  const active = num(u.active, 1) === 1;
  importedUsers++;
  out.push(
    `INSERT INTO app_users (username, password_hash, display_name, role, active) VALUES (${pgStr(username)}, ${pgStr(hash)}, ${pgStr(display)}, ${pgStr(role)}, ${pgBool(active)}) ON CONFLICT (username) DO UPDATE SET password_hash = EXCLUDED.password_hash, display_name = EXCLUDED.display_name, role = EXCLUDED.role, active = EXCLUDED.active;`,
  );
}
out.push('');

// --- C. Products (+ out_of_stock minStock) ---
const minStockByProduct = new Map();
for (const o of tableRows.get('out_of_stock')) {
  if (num(o.active, 1) === 1) {
    minStockByProduct.set(Math.trunc(num(o.product_id)), Math.max(0, Math.round(num(o.out_of_stock_qty, 10))));
  }
}

const usedSkus = new Set();
const usedBarcodes = new Set();
const productInfo = new Map();

for (const p of tableRows.get('product')) {
  const id = Math.trunc(num(p.product_id));
  if (id <= 2) continue; // skip QuickPOS internal rows (ชำระหนี้, ส่วนลด)

  const sku = `P${String(id).padStart(4, '0')}`;
  usedSkus.add(sku);

  let barcode = trunc((p.barcode || '').trim(), 64);
  if (!barcode || usedBarcodes.has(barcode)) {
    barcode = ean13(id);
    while (usedBarcodes.has(barcode)) barcode = ean13(id * 100 + Math.floor(Math.random() * 99));
  }
  usedBarcodes.add(barcode);

  const name = trunc(p.product_name || `สินค้า #${id}`, 255);
  const price = money(p.price, 0);
  const cost = money(p.current_average_cost, 0);
  const rawCat = Math.trunc(num(p.category_id, 0));
  const categoryId = validCatIds.has(rawCat) ? rawCat : fallbackCatId;
  const imageUrl = p.image && String(p.image).trim() ? String(p.image).trim() : null;
  const stock = Math.max(0, Math.round(num(p.stock_qty, 0)));
  const minStock = minStockByProduct.get(id) ?? 10;
  const active = num(p.active, 1) === 1;

  productInfo.set(id, { id, sku, barcode, name, categoryId, stock });
  out.push(
    `INSERT INTO products (id, sku, barcode, name, price, cost_price, category_id, image_url, stock, min_stock, active, created_at, updated_at) VALUES (${id}, ${pgStr(sku)}, ${pgStr(barcode)}, ${pgStr(name)}, ${price}, ${cost}, ${categoryId}, ${pgStr(imageUrl)}, ${stock}, ${minStock}, ${pgBool(active)}, ${pgTs(p.created_at)}, ${pgTs(p.updated_at)});`,
  );
}
out.push('');

// --- D. Extra Pack Barcodes (product_uom -> product_barcodes) ---
let importedExtraBarcodes = 0;
for (const u of tableRows.get('product_uom')) {
  if (num(u.active, 1) !== 1) continue;
  const pid = Math.trunc(num(u.product_id));
  if (!productInfo.has(pid)) continue;
  const bc = trunc((u.barcode || '').trim(), 64);
  if (!bc || usedBarcodes.has(bc)) continue;
  usedBarcodes.add(bc);
  const packQty = Math.max(1, Math.round(num(u.multiple_qty, 1)));
  importedExtraBarcodes++;
  out.push(
    `INSERT INTO product_barcodes (product_id, barcode, pack_qty) VALUES (${pid}, ${pgStr(bc)}, ${packQty});`,
  );
}
out.push('');

// --- E. Cashier Shifts (pos_session -> cashier_shifts) ---
const validShiftIds = new Set();
const openCashiersSeen = new Set();
// Sort descending by id so if multiple sessions are somehow still open for 1 user, only newest stays open
const sortedSessions = [...tableRows.get('pos_session')].sort(
  (a, b) => num(b.pos_session_id) - num(a.pos_session_id),
);
const normalizedShifts = [];
for (const s of sortedSessions) {
  const id = Math.trunc(num(s.pos_session_id));
  if (id <= 0) continue;
  const cashier = trunc(userIdToUsername.get(Math.trunc(num(s.user_id))) || 'admin', 100);
  const opening = money(s.open_cash_amount, 0);
  let closedAt = s.close_datetime && !String(s.close_datetime).startsWith('0000-00-00') ? String(s.close_datetime).trim() : null;
  let counted = s.close_cash_amount != null && s.close_cash_amount !== '' ? money(s.close_cash_amount, 0) : null;

  if (!closedAt) {
    if (num(s.active, 1) === 0 || openCashiersSeen.has(cashier)) {
      closedAt = s.updated_at || s.open_datetime || null;
      if (!counted) counted = opening;
    } else {
      openCashiersSeen.add(cashier);
    }
  }
  validShiftIds.add(id);
  normalizedShifts.push({ id, cashier, openedAt: s.open_datetime, closedAt, opening, counted });
}
normalizedShifts.sort((a, b) => a.id - b.id);
for (const s of normalizedShifts) {
  out.push(
    `INSERT INTO cashier_shifts (id, cashier, opened_at, closed_at, opening, counted) VALUES (${s.id}, ${pgStr(s.cashier)}, ${pgTs(s.openedAt)}, ${s.closedAt ? pgTs(s.closedAt) : 'NULL'}, ${s.opening}, ${s.counted ?? 'NULL'});`,
  );
}
out.push('');

// --- F. Sales Orders & Items (orders + order_lines + order_payment -> sale_orders + sale_items) ---
const paymentByOrder = new Map();
for (const op of tableRows.get('order_payment')) {
  if (num(op.active, 1) !== 1) continue;
  const oid = Math.trunc(num(op.order_id));
  if (!paymentByOrder.has(oid)) {
    paymentByOrder.set(oid, Math.trunc(num(op.payment_id, 1)) === 1 ? 'CASH' : 'TRANSFER');
  }
}

const linesByOrder = new Map();
for (const l of tableRows.get('order_lines')) {
  if (num(l.active, 1) !== 1) continue;
  const oid = Math.trunc(num(l.order_id));
  const pid = Math.trunc(num(l.product_id));
  if (!productInfo.has(pid)) continue;
  if (!linesByOrder.has(oid)) linesByOrder.set(oid, []);
  linesByOrder.get(oid).push(l);
}

const catNameById = new Map();
for (const c of rawCats) catNameById.set(Math.trunc(num(c.category_id)), trunc(c.category_name, 100));
catNameById.set(fallbackCatId, fallbackName);

const usedReceipts = new Set();
let importedOrders = 0;
let importedItems = 0;

for (const o of tableRows.get('orders')) {
  if (num(o.active, 1) !== 1) continue;
  const oid = Math.trunc(num(o.order_id));
  const lines = linesByOrder.get(oid) || [];
  if (lines.length === 0) continue;

  let receiptNo = trunc((o.order_number || `HT-${oid}`).trim(), 50);
  if (usedReceipts.has(receiptNo)) receiptNo = trunc(`${receiptNo}-${oid}`, 50);
  usedReceipts.add(receiptNo);

  const uid = Math.trunc(num(o.user_id));
  const createdBy = trunc(userIdToUsername.get(uid) || 'admin', 100);
  const cashierName = trunc(userIdToDisplay.get(uid) || createdBy, 100);
  const sid = Math.trunc(num(o.pos_session_id));
  const shiftIdSql = validShiftIds.has(sid) ? String(sid) : 'NULL';
  const method = paymentByOrder.get(oid) || 'CASH';
  const refunded = String(o.type) === '0';

  const subtotal = Math.abs(num(o.subtotal, 0));
  const tax = Math.abs(num(o.vat, 0));
  const total = Math.abs(num(o.total, subtotal + tax));
  const discount = Math.max(0, subtotal + tax - total);
  const received = Math.abs(num(o.total_payment, total));
  const change = Math.max(0, num(o.price_change, received - total));

  let itemCount = 0;
  let totalCost = 0;
  const itemSqls = [];

  for (const l of lines) {
    const pid = Math.trunc(num(l.product_id));
    const pInfo = productInfo.get(pid);
    const qty = Math.max(1, Math.round(Math.abs(num(l.qty, 1))));
    const price = Math.abs(num(l.price, 0));
    const lineTotal = Math.abs(num(l.total, price * qty));
    const lineCost = Math.abs(num(l.total_cost, 0));
    const unitCost = qty > 0 ? lineCost / qty : 0;
    const lineProfit = lineTotal - lineCost;
    const marginPct = lineTotal > 0 ? (lineProfit / lineTotal) * 100 : 0;

    itemCount += qty;
    totalCost += lineCost;
    importedItems++;

    itemSqls.push(
      `INSERT INTO sale_items (sale_order_id, product_id, product_name, sku, barcode, category_name, quantity, cost_price, price, line_cost, line_total, line_profit, margin_percent) VALUES (${oid}, ${pid}, ${pgStr(pInfo.name)}, ${pgStr(pInfo.sku)}, ${pgStr(pInfo.barcode)}, ${pgStr(catNameById.get(pInfo.categoryId) || null)}, ${qty}, ${money(unitCost, 0)}, ${money(price, 0)}, ${money(lineCost, 0)}, ${money(lineTotal, 0)}, ${money(lineProfit, -99999999)}, ${clampPct(marginPct)});`,
    );
  }

  const grossProfit = total - totalCost;
  const orderMarginPct = total > 0 ? (grossProfit / total) * 100 : 0;

  importedOrders++;
  out.push(
    `INSERT INTO sale_orders (id, shift_id, receipt_no, cashier_name, created_by, payment_method, received_amount, change_amount, item_count, subtotal, discount, tax, total, total_cost, gross_profit, profit_margin_percent, created_at, refunded, refunded_at, refunded_by) VALUES (${oid}, ${shiftIdSql}, ${pgStr(receiptNo)}, ${pgStr(cashierName)}, ${pgStr(createdBy)}, ${pgStr(method)}, ${money(received, 0)}, ${money(change, 0)}, ${itemCount}, ${money(subtotal, 0)}, ${money(discount, 0)}, ${money(tax, 0)}, ${money(total, 0)}, ${money(totalCost, 0)}, ${money(grossProfit, -99999999)}, ${clampPct(orderMarginPct)}, ${pgTs(o.created_datetime)}, ${pgBool(refunded)}, ${refunded ? pgTs(o.updated_at || o.created_datetime) : 'NULL'}, ${refunded ? pgStr(createdBy) : 'NULL'});`,
  );
  for (const s of itemSqls) out.push(s);
}
out.push('');

// --- G. Stock Movements (stock_move -> stock_movements) ---
let importedMovements = 0;
for (const m of tableRows.get('stock_move')) {
  if (num(m.active, 1) !== 1) continue;
  const pid = Math.trunc(num(m.product_id));
  const pInfo = productInfo.get(pid);
  if (!pInfo) continue;
  const qty = Math.trunc(num(m.qty, 0));
  if (qty === 0) continue; // violates CHECK (quantity <> 0)

  const refType = String(m.ref_type || '');
  let type = 'ADJUST';
  if (refType.toLowerCase().includes('orders')) type = qty < 0 ? 'SALE' : 'REFUND';
  else if (refType.toLowerCase().includes('purchase')) type = 'RECEIVE';
  const note = trunc(`${refType} #${m.ref_id || ''}`.trim(), 255);

  importedMovements++;
  out.push(
    `INSERT INTO stock_movements (product_id, type, quantity, stock_before, stock_after, note, created_by, created_at) VALUES (${pid}, ${pgStr(type)}, ${qty}, ${Math.max(0, pInfo.stock - qty)}, ${pInfo.stock}, ${pgStr(note)}, 'htdocs-import', ${pgTs(m.create_datetime)});`,
  );
}
out.push('');

// --- H. Reset PostgreSQL Sequences ---
const seqTables = ['categories', 'products', 'product_barcodes', 'app_users', 'cashier_shifts', 'sale_orders', 'sale_items', 'stock_movements'];
for (const tbl of seqTables) {
  out.push(`SELECT setval(pg_get_serial_sequence('${tbl}', 'id'), COALESCE((SELECT MAX(id) FROM ${tbl}), 1), true);`);
}

out.push('');
out.push('COMMIT;');
out.push('');

fs.writeFileSync(outputPath, out.join('\n'), 'utf8');

console.log('======================================================');
console.log('  HTDOCS (MySQL) -> TAR_POS (PostgreSQL) CONVERSION OK');
console.log('======================================================');
console.log(`Input   : ${resolvedInput}`);
console.log(`Output  : ${outputPath}`);
console.log(`Summary : categories=${validCatIds.size}, products=${productInfo.size}, extraBarcodes=${importedExtraBarcodes}, users=${importedUsers}, shifts=${normalizedShifts.length}, orders=${importedOrders}, items=${importedItems}, movements=${importedMovements}`);
