package com.pos.backend.htdocs;

import com.pos.backend.dto.SaleDtos;
import com.pos.backend.exception.BusinessException;
import com.pos.backend.exception.NotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
@Profile("htdocs")
@RequiredArgsConstructor
@Slf4j
public class HtdocsSaleService {

    private static final int PAYMENT_CASH_ID = 1;     // เงินสด in shop.payment
    private static final int PAYMENT_TRANSFER_ID = 4; // พร้อมเพย์ in shop.payment

    private final JdbcTemplate jdbc;
    private final HtdocsShiftService shiftService;
    private final HtdocsStockService stockService;

    @Transactional
    public SaleDtos.SaleOrderResponse checkout(SaleDtos.CreateSaleRequest req, String username) {
        Long shiftId = shiftService.requireOpen(username, req.shiftId());
        Long userId = shiftService.resolveActiveUserId(username);

        String receiptNo = (req.receiptNo() != null && !req.receiptNo().isBlank())
                ? req.receiptNo().trim()
                : generateOrderNumber();

        Integer dup = jdbc.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE order_number = ?", Integer.class, receiptNo);
        if (dup != null && dup > 0) {
            throw new BusinessException("เลขบิลซ้ำ ตรวจสอบประวัติการขายก่อนทำรายการใหม่");
        }

        String paymentMethod = (req.paymentMethod() != null && !req.paymentMethod().isBlank())
                ? req.paymentMethod().trim().toUpperCase()
                : "CASH";
        if (!Set.of("CASH", "TRANSFER").contains(paymentMethod)) {
            throw new BusinessException("วิธีชำระเงินไม่ถูกต้อง");
        }

        BigDecimal discount = req.discount() != null ? req.discount() : BigDecimal.ZERO;
        BigDecimal tax = req.tax() != null ? req.tax() : BigDecimal.ZERO;

        List<PreparedLine> lines = new ArrayList<>();
        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal totalCost = BigDecimal.ZERO;

        for (SaleDtos.CreateSaleItemRequest itemReq : req.items()) {
            List<ProductRow> found = jdbc.query(
                    "SELECT product_id, product_name, price, current_average_cost, active " +
                            "FROM product WHERE product_id = ? FOR UPDATE",
                    (rs, i) -> new ProductRow(
                            rs.getLong("product_id"),
                            rs.getString("product_name"),
                            rs.getBigDecimal("price"),
                            rs.getBigDecimal("current_average_cost"),
                            rs.getInt("active") == 1
                    ),
                    itemReq.productId()
            );
            if (found.isEmpty()) {
                throw new NotFoundException("ไม่พบสินค้า id: " + itemReq.productId());
            }
            ProductRow product = found.get(0);
            if (!product.active()) {
                throw new BusinessException("สินค้า \"" + product.name() + "\" ปิดการใช้งานอยู่");
            }
            int qty = itemReq.quantity();
            if (qty <= 0) {
                throw new BusinessException("จำนวนสินค้าต้องมากกว่า 0");
            }
            BigDecimal price = product.price() != null ? product.price() : BigDecimal.ZERO;
            if (itemReq.price() != null && price.compareTo(itemReq.price()) != 0) {
                throw new BusinessException("ราคาสินค้าเปลี่ยน กรุณาตรวจสอบตะกร้าอีกครั้ง");
            }
            BigDecimal cost = product.cost() != null ? product.cost() : BigDecimal.ZERO;
            BigDecimal lineTotal = price.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineCost = cost.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
            BigDecimal unitMargin = price.subtract(cost).setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineMargin = lineTotal.subtract(lineCost).setScale(2, RoundingMode.HALF_UP);

            lines.add(new PreparedLine(product.id(), qty, price, lineCost, unitMargin, lineMargin, lineTotal));
            subtotal = subtotal.add(lineTotal);
            totalCost = totalCost.add(lineCost);
        }

        if (discount.signum() < 0 || discount.compareTo(subtotal) > 0 || tax.signum() < 0
                || discount.scale() > 2 || tax.scale() > 2) {
            throw new BusinessException("ส่วนลดหรือภาษีไม่ถูกต้อง");
        }

        final BigDecimal finalSubtotal = subtotal.setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = finalSubtotal.subtract(discount).add(tax).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalMargin = total.subtract(totalCost).setScale(2, RoundingMode.HALF_UP);

        BigDecimal received = "TRANSFER".equals(paymentMethod) ? total : req.receivedAmount();
        if (received == null || received.scale() > 2 || received.compareTo(total) < 0) {
            throw new BusinessException("จำนวนเงินที่รับไม่ถูกต้อง");
        }
        BigDecimal change = received.subtract(total).setScale(2, RoundingMode.HALF_UP);

        String prefix = receiptPrefix();
        String sessionReceiptNo = generateSessionReceiptNo(prefix, shiftId);
        String yearReceiptNo = generateYearReceiptNo(prefix);

        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO orders (
                        order_number, session_receipt_number, year_receipt_number,
                        subtotal, vat, total, total_payment, total_recive, payment_amount,
                        total_margin, price_change, user_id, pos_session_id,
                        created_datetime, is_vat, type, active, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(), ?, '1', 1, NOW())
                    """,
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, receiptNo);
            ps.setString(2, sessionReceiptNo);
            ps.setString(3, yearReceiptNo);
            ps.setBigDecimal(4, finalSubtotal);
            ps.setBigDecimal(5, tax);
            ps.setBigDecimal(6, total);
            ps.setBigDecimal(7, received);
            ps.setBigDecimal(8, received);
            ps.setBigDecimal(9, total);
            ps.setBigDecimal(10, totalMargin);
            ps.setBigDecimal(11, change);
            ps.setLong(12, userId);
            ps.setLong(13, shiftId);
            ps.setString(14, tax.signum() > 0 ? "1" : "0");
            return ps;
        }, kh);

        Long orderId = kh.getKey().longValue();

        for (PreparedLine line : lines) {
            jdbc.update(
                    """
                    INSERT INTO order_lines (
                        product_id, order_id, price, vat, margin, total_vat, total_margin,
                        subtotal, total, qty, active, is_edit, total_cost, updated_at
                    ) VALUES (?, ?, ?, 0, ?, 0, ?, ?, ?, ?, 1, 0, ?, NOW())
                    """,
                    line.productId(), orderId, line.price(), line.unitMargin(), line.lineMargin(),
                    line.lineTotal(), line.lineTotal(), line.qty(), line.lineCost()
            );

            stockService.applyWithRef(line.productId(), -line.qty(), "App\\Models\\Orders", String.valueOf(orderId));
        }

        int paymentId = "TRANSFER".equals(paymentMethod) ? PAYMENT_TRANSFER_ID : PAYMENT_CASH_ID;
        jdbc.update(
                "INSERT INTO order_payment (payment_id, order_id, amount, active) VALUES (?, ?, ?, 1)",
                paymentId, orderId, total.doubleValue()
        );

        log.info("htdocs sale recorded: orderId={}, receiptNo={}, total={}, method={}",
                orderId, receiptNo, total, paymentMethod);
        return getByOrderId(orderId);
    }

    @Transactional
    public SaleDtos.SaleOrderResponse refund(String receiptNo, Long shiftId, String username) {
        shiftService.requireOpen(username, shiftId);

        List<Object[]> rows = jdbc.query(
                "SELECT order_id, type FROM orders WHERE order_number = ? AND active = 1 FOR UPDATE",
                (rs, i) -> new Object[]{rs.getLong("order_id"), rs.getString("type")},
                receiptNo
        );
        if (rows.isEmpty()) {
            throw new NotFoundException("ไม่พบใบเสร็จเลขที่: " + receiptNo);
        }
        Long orderId = (Long) rows.get(0)[0];
        String type = (String) rows.get(0)[1];
        if ("0".equals(type)) {
            throw new BusinessException("บิลนี้ถูกคืนไปแล้ว");
        }

        List<Object[]> lineRows = jdbc.query(
                "SELECT product_id, qty FROM order_lines WHERE order_id = ? AND active = 1",
                (rs, i) -> new Object[]{rs.getLong("product_id"), (int) Math.round(Math.abs(rs.getDouble("qty")))},
                orderId
        );
        for (Object[] lr : lineRows) {
            Long productId = (Long) lr[0];
            int qty = (int) lr[1];
            if (qty > 0 && productId > 2) {
                stockService.applyWithRef(productId, qty, "App\\Models\\Orders", "REFUND:" + orderId);
            }
        }

        jdbc.update("UPDATE orders SET type = '0', updated_at = NOW() WHERE order_id = ?", orderId);
        log.info("htdocs sale refunded: orderId={}, receiptNo={}, by={}", orderId, receiptNo, username);
        return getByOrderId(orderId);
    }

    @Transactional(readOnly = true)
    public List<SaleDtos.SaleOrderResponse> list(int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 500);
        List<Long> orderIds = jdbc.query(
                "SELECT order_id FROM orders WHERE active = 1 ORDER BY created_datetime DESC, order_id DESC LIMIT ?",
                (rs, i) -> rs.getLong("order_id"),
                safeLimit
        );
        return loadOrderResponses(orderIds);
    }

    @Transactional(readOnly = true)
    public List<SaleDtos.SaleOrderResponse> listByShift(Long shiftId) {
        List<Long> orderIds = jdbc.query(
                "SELECT order_id FROM orders WHERE pos_session_id = ? AND active = 1 ORDER BY created_datetime DESC, order_id DESC",
                (rs, i) -> rs.getLong("order_id"),
                shiftId
        );
        return loadOrderResponses(orderIds);
    }

    @Transactional(readOnly = true)
    public SaleDtos.SaleOrderResponse getByReceiptNo(String receiptNo) {
        List<Long> ids = jdbc.query(
                "SELECT order_id FROM orders WHERE order_number = ? AND active = 1 LIMIT 1",
                (rs, i) -> rs.getLong("order_id"),
                receiptNo
        );
        if (ids.isEmpty()) {
            throw new NotFoundException("ไม่พบใบเสร็จเลขที่: " + receiptNo);
        }
        return getByOrderId(ids.get(0));
    }

    @Transactional(readOnly = true)
    public SaleDtos.DailySalesSummaryResponse getSummary(String period, LocalDate customStart, LocalDate customEnd) {
        LocalDate today = LocalDate.now();
        LocalDateTime start;
        LocalDateTime end;
        String dateLabel;
        String mode = (period != null && !period.isBlank()) ? period.toLowerCase().trim() : "today";

        switch (mode) {
            case "yesterday" -> {
                LocalDate y = today.minusDays(1);
                start = y.atStartOfDay();
                end = y.atTime(LocalTime.MAX);
                dateLabel = "เมื่อวานนี้";
            }
            case "last7days" -> {
                start = today.minusDays(6).atStartOfDay();
                end = today.atTime(LocalTime.MAX);
                dateLabel = "7 วันล่าสุด";
            }
            case "last30days" -> {
                start = today.minusDays(29).atStartOfDay();
                end = today.atTime(LocalTime.MAX);
                dateLabel = "30 วันล่าสุด";
            }
            case "custom" -> {
                LocalDate s = customStart != null ? customStart : today;
                LocalDate e = customEnd != null ? customEnd : today;
                start = s.atStartOfDay();
                end = e.atTime(LocalTime.MAX);
                dateLabel = s + " - " + e;
            }
            default -> {
                start = today.atStartOfDay();
                end = today.atTime(LocalTime.MAX);
                dateLabel = "วันนี้";
            }
        }

        List<Long> orderIds = jdbc.query(
                "SELECT order_id FROM orders WHERE active = 1 AND created_datetime >= ? AND created_datetime <= ? ORDER BY created_datetime DESC",
                (rs, i) -> rs.getLong("order_id"),
                Timestamp.valueOf(start), Timestamp.valueOf(end)
        );
        List<SaleDtos.SaleOrderResponse> orders = loadOrderResponses(orderIds);
        List<SaleDtos.SaleOrderResponse> activeOrders = orders.stream()
                .filter(o -> !Boolean.TRUE.equals(o.refunded()))
                .toList();

        BigDecimal totalRevenue = BigDecimal.ZERO;
        BigDecimal totalCost = BigDecimal.ZERO;
        int totalItemsSold = 0;

        Map<Long, ProductAcc> map = new LinkedHashMap<>();
        for (SaleDtos.SaleOrderResponse o : activeOrders) {
            totalRevenue = totalRevenue.add(o.total());
            totalCost = totalCost.add(o.totalCost());
            for (SaleDtos.SaleItemResponse item : o.items()) {
                totalItemsSold += item.quantity();
                ProductAcc acc = map.computeIfAbsent(item.productId(),
                        k -> new ProductAcc(item.productId(), item.productName(), item.sku(), item.barcode(), item.categoryName()));
                acc.qty += item.quantity();
                acc.sales = acc.sales.add(item.lineTotal());
                acc.cost = acc.cost.add(item.lineCost());
                acc.profit = acc.profit.add(item.lineProfit());
            }
        }

        BigDecimal grossProfit = totalRevenue.subtract(totalCost).setScale(2, RoundingMode.HALF_UP);
        BigDecimal marginPct = totalRevenue.compareTo(BigDecimal.ZERO) > 0
                ? grossProfit.divide(totalRevenue, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        List<SaleDtos.ProductSalesSummaryResponse> products = map.values().stream()
                .map(ProductAcc::toDto)
                .sorted((a, b) -> b.totalSales().compareTo(a.totalSales()))
                .toList();

        return new SaleDtos.DailySalesSummaryResponse(
                dateLabel,
                activeOrders.size(),
                totalItemsSold,
                totalRevenue.setScale(2, RoundingMode.HALF_UP),
                totalCost.setScale(2, RoundingMode.HALF_UP),
                grossProfit,
                marginPct,
                products,
                orders
        );
    }

    private List<SaleDtos.SaleOrderResponse> loadOrderResponses(List<Long> orderIds) {
        List<SaleDtos.SaleOrderResponse> list = new ArrayList<>(orderIds.size());
        for (Long id : orderIds) {
            list.add(getByOrderId(id));
        }
        return list;
    }

    private SaleDtos.SaleOrderResponse getByOrderId(Long orderId) {
        List<SaleDtos.SaleItemResponse> items = jdbc.query(
                """
                SELECT ol.product_id, p.product_name, p.barcode, c.category_name,
                       ol.qty, ol.price, ol.total_cost, ol.total, ol.total_margin
                FROM order_lines ol
                JOIN product p ON p.product_id = ol.product_id
                LEFT JOIN category c ON c.category_id = p.category_id
                WHERE ol.order_id = ? AND ol.active = 1
                ORDER BY ol.order_line_id ASC
                """,
                (rs, i) -> {
                    long pid = rs.getLong("product_id");
                    int qty = Math.max(1, (int) Math.round(Math.abs(rs.getDouble("qty"))));
                    BigDecimal price = bd(rs.getBigDecimal("price"));
                    BigDecimal lineTotal = bd(rs.getBigDecimal("total")).abs();
                    BigDecimal lineCost = bd(rs.getBigDecimal("total_cost")).abs();
                    BigDecimal unitCost = qty > 0
                            ? lineCost.divide(BigDecimal.valueOf(qty), 2, RoundingMode.HALF_UP)
                            : BigDecimal.ZERO;
                    BigDecimal lineProfit = lineTotal.subtract(lineCost).setScale(2, RoundingMode.HALF_UP);
                    BigDecimal marginPct = lineTotal.compareTo(BigDecimal.ZERO) > 0
                            ? lineProfit.divide(lineTotal, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                            : BigDecimal.ZERO;

                    return new SaleDtos.SaleItemResponse(
                            pid,
                            rs.getString("product_name"),
                            String.format("P%04d", pid),
                            rs.getString("barcode") != null ? rs.getString("barcode") : "",
                            rs.getString("category_name"),
                            qty,
                            unitCost,
                            price,
                            lineCost,
                            lineTotal,
                            lineProfit,
                            marginPct
                    );
                },
                orderId
        );

        String paymentMethod = jdbc.query(
                "SELECT payment_id FROM order_payment WHERE order_id = ? AND active = 1 ORDER BY order_payment_id ASC LIMIT 1",
                (rs, i) -> rs.getInt("payment_id") == PAYMENT_CASH_ID ? "CASH" : "TRANSFER",
                orderId
        ).stream().findFirst().orElse("CASH");

        return jdbc.queryForObject(
                """
                SELECT o.order_number, o.pos_session_id, o.created_datetime, o.updated_at,
                       o.subtotal, o.vat, o.total, o.total_payment, o.price_change, o.type,
                       COALESCE(NULLIF(TRIM(CONCAT(u.name, ' ', u.last_name)), ''), u.username) AS cashier_name
                FROM orders o
                LEFT JOIN users u ON u.id = o.user_id
                WHERE o.order_id = ?
                """,
                (rs, i) -> {
                    String receiptNo = rs.getString("order_number");
                    Timestamp created = rs.getTimestamp("created_datetime");
                    Timestamp updated = rs.getTimestamp("updated_at");
                    boolean refunded = "0".equals(rs.getString("type"));

                    BigDecimal subtotal = bd(rs.getBigDecimal("subtotal")).abs();
                    BigDecimal vat = bd(rs.getBigDecimal("vat")).abs();
                    BigDecimal total = bd(rs.getBigDecimal("total")).abs();
                    BigDecimal discount = subtotal.add(vat).subtract(total).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
                    BigDecimal received = bd(rs.getBigDecimal("total_payment")).abs();
                    BigDecimal change = bd(rs.getBigDecimal("price_change")).max(BigDecimal.ZERO);

                    BigDecimal totalCost = items.stream().map(SaleDtos.SaleItemResponse::lineCost)
                            .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
                    BigDecimal grossProfit = total.subtract(totalCost).setScale(2, RoundingMode.HALF_UP);
                    BigDecimal marginPct = total.compareTo(BigDecimal.ZERO) > 0
                            ? grossProfit.divide(total, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                            : BigDecimal.ZERO;
                    int itemCount = items.stream().mapToInt(SaleDtos.SaleItemResponse::quantity).sum();

                    return new SaleDtos.SaleOrderResponse(
                            receiptNo,
                            rs.getLong("pos_session_id"),
                            receiptNo,
                            created != null ? created.toLocalDateTime().format(DateTimeFormatter.ISO_DATE_TIME) : "",
                            rs.getString("cashier_name") != null ? rs.getString("cashier_name") : "พนักงานขาย",
                            paymentMethod,
                            received,
                            change,
                            itemCount,
                            subtotal,
                            discount,
                            vat,
                            total,
                            totalCost,
                            grossProfit,
                            marginPct,
                            refunded,
                            refunded && updated != null ? updated.toLocalDateTime().format(DateTimeFormatter.ISO_DATE_TIME) : null,
                            refunded ? rs.getString("cashier_name") : null,
                            items
                    );
                },
                orderId
        );
    }

    private String receiptPrefix() {
        List<String> rows = jdbc.query(
                "SELECT meta_value FROM metadata WHERE active = 1 AND meta_module = 'printer' AND meta_key = 'prefix_receipt' LIMIT 1",
                (rs, i) -> rs.getString("meta_value")
        );
        return (!rows.isEmpty() && rows.get(0) != null && !rows.get(0).isBlank()) ? rows.get(0).trim() : "INV";
    }

    private String generateOrderNumber() {
        LocalDate now = LocalDate.now();
        String ym = now.format(DateTimeFormatter.ofPattern("yyyy-MM"));
        Integer cnt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE created_datetime LIKE ?", Integer.class, ym + "%");
        return "#" + now.getYear() + "/" + String.format("%02d", now.getMonthValue()) + "/" + ((cnt != null ? cnt : 0) + 1);
    }

    private String generateSessionReceiptNo(String prefix, Long shiftId) {
        Integer cnt = jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE pos_session_id = ?", Integer.class, shiftId);
        return prefix + "/" + shiftId + "/" + ((cnt != null ? cnt : 0) + 1);
    }

    private String generateYearReceiptNo(String prefix) {
        int year = LocalDate.now().getYear();
        Integer cnt = jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_datetime LIKE ?", Integer.class, year + "%");
        return prefix + "/" + year + "/" + ((cnt != null ? cnt : 0) + 1);
    }

    private static BigDecimal bd(BigDecimal v) {
        return v != null ? v.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2);
    }

    private record ProductRow(Long id, String name, BigDecimal price, BigDecimal cost, boolean active) {}
    private record PreparedLine(Long productId, int qty, BigDecimal price, BigDecimal lineCost,
                                BigDecimal unitMargin, BigDecimal lineMargin, BigDecimal lineTotal) {}

    private static class ProductAcc {
        final Long id;
        final String name, sku, barcode, category;
        int qty = 0;
        BigDecimal sales = BigDecimal.ZERO, cost = BigDecimal.ZERO, profit = BigDecimal.ZERO;

        ProductAcc(Long id, String name, String sku, String barcode, String category) {
            this.id = id; this.name = name; this.sku = sku; this.barcode = barcode; this.category = category;
        }

        SaleDtos.ProductSalesSummaryResponse toDto() {
            BigDecimal m = sales.compareTo(BigDecimal.ZERO) > 0
                    ? profit.divide(sales, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            return new SaleDtos.ProductSalesSummaryResponse(id, name, sku, barcode, category, qty,
                    sales.setScale(2, RoundingMode.HALF_UP), cost.setScale(2, RoundingMode.HALF_UP),
                    profit.setScale(2, RoundingMode.HALF_UP), m);
        }
    }
}
