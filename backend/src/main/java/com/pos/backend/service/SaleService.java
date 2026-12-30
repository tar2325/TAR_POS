package com.pos.backend.service;

import com.pos.backend.dto.SaleDtos;
import com.pos.backend.exception.BusinessException;
import com.pos.backend.exception.NotFoundException;
import com.pos.backend.model.Product;
import com.pos.backend.model.SaleItem;
import com.pos.backend.model.SaleOrder;
import com.pos.backend.model.StockMovementType;
import com.pos.backend.repository.SaleOrderRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class SaleService {

    private final SaleOrderRepository saleOrderRepository;
    private final StockService stockService;
    private final ShiftService shifts;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    @Transactional
    public SaleDtos.SaleOrderResponse checkout(SaleDtos.CreateSaleRequest req, String username) {
        String receiptNo = (req.receiptNo() != null && !req.receiptNo().isBlank())
                ? req.receiptNo().trim()
                : "RCP-" + System.currentTimeMillis();

        shifts.requireOpen(username, req.shiftId());
        if (saleOrderRepository.findByReceiptNo(receiptNo).isPresent()) {
            throw new BusinessException("เลขบิลซ้ำ ตรวจสอบประวัติการขายก่อนทำรายการใหม่");
        }

        String cashier = (req.cashierName() != null && !req.cashierName().isBlank())
                ? req.cashierName().trim()
                : username;

        String paymentMethod = (req.paymentMethod() != null && !req.paymentMethod().isBlank())
                ? req.paymentMethod().trim()
                : "CASH";

        BigDecimal discount = req.discount() != null ? req.discount() : BigDecimal.ZERO;
        BigDecimal tax = req.tax() != null ? req.tax() : BigDecimal.ZERO;

        SaleOrder order = SaleOrder.builder()
                .shiftId(req.shiftId())
                .receiptNo(receiptNo)
                .cashierName(cashier)
                .createdBy(username)
                .paymentMethod(paymentMethod)
                .receivedAmount(req.receivedAmount() != null ? req.receivedAmount() : BigDecimal.ZERO)
                .changeAmount(req.changeAmount() != null ? req.changeAmount() : BigDecimal.ZERO)
                .discount(discount)
                .tax(tax)
                .createdAt(LocalDateTime.now())
                .build();

        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal totalCost = BigDecimal.ZERO;
        int totalItemCount = 0;

        Map<Long, Product> products = stockService.lockAll(
                req.items().stream().map(SaleDtos.CreateSaleItemRequest::productId).toList());
        List<SaleItem> items = new ArrayList<>();
        List<StockService.StockChange> stockChanges = new ArrayList<>();

        for (SaleDtos.CreateSaleItemRequest itemReq : req.items()) {
            Product product = products.get(itemReq.productId());

            if (!Boolean.TRUE.equals(product.getActive())) {
                throw new BusinessException("สินค้า \"" + product.getName() + "\" ปิดการใช้งานอยู่");
            }

            int qty = itemReq.quantity();
            if (qty <= 0) {
                throw new BusinessException("จำนวนสินค้าต้องมากกว่า 0");
            }

            stockChanges.add(new StockService.StockChange(product, -qty));

            BigDecimal price = product.getPrice();
            if (itemReq.price() != null && price.compareTo(itemReq.price()) != 0)
                throw new BusinessException("ราคาสินค้าเปลี่ยน กรุณาตรวจสอบตะกร้าอีกครั้ง");
            BigDecimal costPrice = product.getCostPrice() != null ? product.getCostPrice() : BigDecimal.ZERO;

            BigDecimal lineCost = costPrice.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineTotal = price.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineProfit = lineTotal.subtract(lineCost).setScale(2, RoundingMode.HALF_UP);
            BigDecimal marginPercent = lineTotal.compareTo(BigDecimal.ZERO) > 0
                    ? lineProfit.divide(lineTotal, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;

            String categoryName = product.getCategory() != null ? product.getCategory().getName() : null;

            SaleItem item = SaleItem.builder()
                    .product(product)
                    .productName(product.getName())
                    .sku(product.getSku())
                    .barcode(product.getBarcode())
                    .categoryName(categoryName)
                    .quantity(qty)
                    .costPrice(costPrice)
                    .price(price)
                    .lineCost(lineCost)
                    .lineTotal(lineTotal)
                    .lineProfit(lineProfit)
                    .marginPercent(marginPercent)
                    .build();

            items.add(item);

            subtotal = subtotal.add(lineTotal);
            totalCost = totalCost.add(lineCost);
            totalItemCount += qty;
        }

        stockService.applyAll(stockChanges, StockMovementType.SALE, "ขายสินค้า บิล " + receiptNo, username);

        BigDecimal total = subtotal.subtract(discount).add(tax).setScale(2, RoundingMode.HALF_UP);
        BigDecimal grossProfit = total.subtract(totalCost).setScale(2, RoundingMode.HALF_UP);
        BigDecimal profitMarginPercent = total.compareTo(BigDecimal.ZERO) > 0
                ? grossProfit.divide(total, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        if (discount.signum()<0 || discount.compareTo(subtotal)>0 || tax.signum()<0
                || discount.scale()>2 || tax.scale()>2)
            throw new BusinessException("ส่วนลดหรือภาษีไม่ถูกต้อง");
        if (!Set.of("CASH","TRANSFER").contains(paymentMethod))
            throw new BusinessException("วิธีชำระเงินไม่ถูกต้อง");
        BigDecimal received = req.receivedAmount();
        if ("TRANSFER".equals(paymentMethod)) received = total;
        if (received == null || received.scale()>2 || received.compareTo(total)<0)
            throw new BusinessException("จำนวนเงินที่รับไม่ถูกต้อง");
        order.setReceivedAmount(received);
        order.setChangeAmount(received.subtract(total));
        order.setItemCount(totalItemCount);
        order.setSubtotal(subtotal);
        order.setTotal(total);
        order.setTotalCost(totalCost);
        order.setGrossProfit(grossProfit);
        order.setProfitMarginPercent(profitMarginPercent);

        SaleOrder saved = saveWithItems(order, items);
        log.info("Sale recorded: receiptNo={}, total={}, items={}", saved.getReceiptNo(), saved.getTotal(), saved.getItemCount());
        return SaleDtos.SaleOrderResponse.from(saved);
    }

    /**
     * Hibernate sends one insert per item because of the IDENTITY id, so the items go out in a
     * JDBC batch instead. The order is detached first, otherwise it would insert them again.
     */
    private SaleOrder saveWithItems(SaleOrder order, List<SaleItem> items) {
        SaleOrder saved = saleOrderRepository.saveAndFlush(order);
        entityManager.detach(saved);
        jdbc.batchUpdate("""
                INSERT INTO sale_items
                    (sale_order_id, product_id, product_name, sku, barcode, category_name, quantity,
                     cost_price, price, line_cost, line_total, line_profit, margin_percent)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, items.stream().map(i -> new Object[]{
                saved.getId(), i.getProduct().getId(), i.getProductName(), i.getSku(), i.getBarcode(),
                i.getCategoryName(), i.getQuantity(), i.getCostPrice(), i.getPrice(), i.getLineCost(),
                i.getLineTotal(), i.getLineProfit(), i.getMarginPercent()}).toList(),
                new int[]{Types.BIGINT, Types.BIGINT, Types.VARCHAR, Types.VARCHAR, Types.VARCHAR,
                        Types.VARCHAR, Types.INTEGER, Types.NUMERIC, Types.NUMERIC, Types.NUMERIC,
                        Types.NUMERIC, Types.NUMERIC, Types.NUMERIC});
        items.forEach(saved::addItem);
        return saved;
    }

    @Transactional(readOnly = true)
    public List<SaleDtos.SaleOrderResponse> list(int limit) {
        PageRequest page = PageRequest.of(0, Math.min(Math.max(limit, 1), 500));
        List<Long> ids = saleOrderRepository.findRecentIds(page);
        if (ids.isEmpty()) return List.of();
        return saleOrderRepository.findByIdsWithItems(ids).stream()
                .map(SaleDtos.SaleOrderResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SaleDtos.SaleOrderResponse> listByShift(Long shiftId) {
        return saleOrderRepository.findByShiftIdWithItems(shiftId).stream()
                .map(SaleDtos.SaleOrderResponse::from)
                .toList();
    }

    @Transactional
    public SaleDtos.SaleOrderResponse refund(String receiptNo, Long shiftId, String username) {
        shifts.requireOpen(username, shiftId);

        SaleOrder order = saleOrderRepository.findByReceiptNoWithItems(receiptNo)
                .orElseThrow(() -> new NotFoundException("ไม่พบใบเสร็จเลขที่: " + receiptNo));

        if (Boolean.TRUE.equals(order.getRefunded())) {
            throw new BusinessException("บิลนี้ถูกคืนไปแล้ว");
        }

        Map<Long, Product> products = stockService.lockAll(
                order.getItems().stream().map(item -> item.getProduct().getId()).toList());
        stockService.applyAll(
                order.getItems().stream()
                        .map(item -> new StockService.StockChange(
                                products.get(item.getProduct().getId()), item.getQuantity()))
                        .toList(),
                StockMovementType.REFUND, "คืนสินค้า บิล " + receiptNo, username);

        order.setRefunded(true);
        order.setRefundedAt(LocalDateTime.now());
        order.setRefundedBy(username);
        order.setRefundShiftId(shiftId);

        SaleOrder saved = saleOrderRepository.save(order);
        log.info("Sale refunded: receiptNo={}, shiftId={}, by={}", receiptNo, shiftId, username);
        return SaleDtos.SaleOrderResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public SaleDtos.SaleOrderResponse getByReceiptNo(String receiptNo) {
        return saleOrderRepository.findByReceiptNoWithItems(receiptNo)
                .map(SaleDtos.SaleOrderResponse::from)
                .orElseThrow(() -> new NotFoundException("ไม่พบใบเสร็จเลขที่: " + receiptNo));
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
                LocalDate yesterday = today.minusDays(1);
                start = yesterday.atStartOfDay();
                end = yesterday.atTime(LocalTime.MAX);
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
            default -> { // "today"
                start = today.atStartOfDay();
                end = today.atTime(LocalTime.MAX);
                dateLabel = "วันนี้";
            }
        }

        List<SaleOrder> orders = saleOrderRepository.findByCreatedAtBetweenWithItems(start, end);
        List<SaleOrder> activeOrders = orders.stream()
                .filter(o -> !Boolean.TRUE.equals(o.getRefunded()))
                .toList();

        BigDecimal totalRevenue = BigDecimal.ZERO;
        BigDecimal totalCost = BigDecimal.ZERO;
        int totalItemsSold = 0;

        Map<Long, ProductSummaryAccumulator> productMap = new LinkedHashMap<>();

        for (SaleOrder order : activeOrders) {
            totalRevenue = totalRevenue.add(order.getTotal());
            totalCost = totalCost.add(order.getTotalCost());

            for (SaleItem item : order.getItems()) {
                totalItemsSold += item.getQuantity();

                Long pId = item.getProduct().getId();
                ProductSummaryAccumulator acc = productMap.computeIfAbsent(pId, k -> new ProductSummaryAccumulator(
                        pId,
                        item.getProductName(),
                        item.getSku(),
                        item.getBarcode(),
                        item.getCategoryName()
                ));
                acc.quantitySold += item.getQuantity();
                acc.totalSales = acc.totalSales.add(item.getLineTotal());
                acc.totalCost = acc.totalCost.add(item.getLineCost());
                acc.grossProfit = acc.grossProfit.add(item.getLineProfit());
            }
        }

        BigDecimal grossProfit = totalRevenue.subtract(totalCost).setScale(2, RoundingMode.HALF_UP);
        BigDecimal profitMarginPercent = totalRevenue.compareTo(BigDecimal.ZERO) > 0
                ? grossProfit.divide(totalRevenue, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        List<SaleDtos.ProductSalesSummaryResponse> productSummaries = productMap.values().stream()
                .map(ProductSummaryAccumulator::toResponse)
                .sorted((a, b) -> b.totalSales().compareTo(a.totalSales()))
                .toList();

        List<SaleDtos.SaleOrderResponse> orderResponses = orders.stream()
                .map(SaleDtos.SaleOrderResponse::from)
                .toList();

        return new SaleDtos.DailySalesSummaryResponse(
                dateLabel,
                activeOrders.size(),
                totalItemsSold,
                totalRevenue.setScale(2, RoundingMode.HALF_UP),
                totalCost.setScale(2, RoundingMode.HALF_UP),
                grossProfit,
                profitMarginPercent,
                productSummaries,
                orderResponses
        );
    }

    private static class ProductSummaryAccumulator {
        final Long productId;
        final String productName;
        final String sku;
        final String barcode;
        final String categoryName;
        int quantitySold = 0;
        BigDecimal totalSales = BigDecimal.ZERO;
        BigDecimal totalCost = BigDecimal.ZERO;
        BigDecimal grossProfit = BigDecimal.ZERO;

        ProductSummaryAccumulator(Long productId, String productName, String sku, String barcode, String categoryName) {
            this.productId = productId;
            this.productName = productName;
            this.sku = sku;
            this.barcode = barcode;
            this.categoryName = categoryName;
        }

        SaleDtos.ProductSalesSummaryResponse toResponse() {
            BigDecimal margin = totalSales.compareTo(BigDecimal.ZERO) > 0
                    ? grossProfit.divide(totalSales, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            return new SaleDtos.ProductSalesSummaryResponse(
                    productId,
                    productName,
                    sku,
                    barcode,
                    categoryName,
                    quantitySold,
                    totalSales.setScale(2, RoundingMode.HALF_UP),
                    totalCost.setScale(2, RoundingMode.HALF_UP),
                    grossProfit.setScale(2, RoundingMode.HALF_UP),
                    margin
            );
        }
    }
}
