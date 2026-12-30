package com.pos.backend.service;

import com.pos.backend.TripCounter;
import com.pos.backend.dto.SaleDtos;
import com.pos.backend.exception.BusinessException;
import com.pos.backend.model.AppUser;
import com.pos.backend.model.Category;
import com.pos.backend.model.Product;
import com.pos.backend.model.UserRole;
import com.pos.backend.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The cloud database can be far from the backend, so every statement sent costs a full network
 * round trip. A long bill must not need more trips than a short one.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TripCounter.class)
class CheckoutRoundTripTest {

    private static final String CASHIER = "trip_cashier";

    @Autowired private SaleService sales;
    @Autowired private ShiftService shifts;
    @Autowired private SaleOrderRepository orders;
    @Autowired private ShiftRepository shiftRepository;
    @Autowired private StockMovementRepository movements;
    @Autowired private ProductBarcodeRepository barcodes;
    @Autowired private ProductRepository products;
    @Autowired private CategoryRepository categories;
    @Autowired private AppUserRepository users;

    private Long shiftId;
    private final List<Product> stocked = new ArrayList<>();

    @BeforeEach
    void setUp() {
        orders.deleteAll();
        shiftRepository.deleteAll();
        movements.deleteAll();
        barcodes.deleteAll();
        products.deleteAll();
        categories.deleteAll();
        users.deleteAll();

        users.save(AppUser.builder().username(CASHIER).passwordHash("x").displayName("ทดสอบ")
                .role(UserRole.CASHIER).active(true).build());
        shiftId = shifts.open(CASHIER, BigDecimal.TEN).id();
        for (int i = 0; i < 10; i++) {
            Category category = categories.save(Category.builder().name("หมวด " + i).icon("x")
                    .sortOrder(i).active(true).build());
            stocked.add(products.save(Product.builder().sku("T" + i).barcode("885000000000" + i)
                    .name("สินค้า " + i).price(BigDecimal.TEN).costPrice(BigDecimal.ONE)
                    .category(category).stock(20).minStock(1).active(true).build()));
        }
    }

    private SaleDtos.CreateSaleRequest bill(String receiptNo, int lines) {
        return new SaleDtos.CreateSaleRequest(shiftId, receiptNo, "ทดสอบ", "CASH",
                BigDecimal.valueOf(1000), null, null, null,
                stocked.stream().limit(lines)
                        .map(p -> new SaleDtos.CreateSaleItemRequest(p.getId(), 2, null)).toList());
    }

    @Test
    @DisplayName("a 10-line bill needs no more database trips than a 1-line bill")
    void checkoutTripsDoNotGrowWithLines() {
        int one = TripCounter.count(() -> sales.checkout(bill("RCP-ONE", 1), CASHIER));
        int ten = TripCounter.count(() -> sales.checkout(bill("RCP-TEN", 10), CASHIER));
        assertTrue(one > 0, "counter is not attached");
        assertEquals(one, ten);
    }

    @Test
    @DisplayName("refund trips do not grow with lines either")
    void refundTripsDoNotGrowWithLines() {
        sales.checkout(bill("RCP-ONE", 1), CASHIER);
        sales.checkout(bill("RCP-TEN", 10), CASHIER);
        int one = TripCounter.count(() -> sales.refund("RCP-ONE", shiftId, CASHIER));
        int ten = TripCounter.count(() -> sales.refund("RCP-TEN", shiftId, CASHIER));
        assertEquals(one, ten);
    }

    @Test
    @DisplayName("every line is stored once with its stock movement")
    void storesLinesAndMovements() {
        var response = sales.checkout(bill("RCP-TEN", 10), CASHIER);
        assertEquals(10, response.items().size());

        var stored = sales.getByReceiptNo("RCP-TEN");
        assertEquals(10, stored.items().size());
        assertEquals("หมวด 0", stored.items().get(0).categoryName());
        assertEquals(10, movements.count());
        var movement = movements.findAll().get(0);
        assertEquals(-2, movement.getQuantity());
        assertEquals(20, movement.getStockBefore());
        assertEquals(18, movement.getStockAfter());
        assertTrue(products.findAll().stream().allMatch(p -> p.getStock() == 18));
    }

    @Test
    @DisplayName("one short line cancels the whole bill")
    void shortLineCancelsWholeBill() {
        Product last = stocked.get(9);
        last.setStock(1);
        products.save(last);
        assertThrows(BusinessException.class, () -> sales.checkout(bill("RCP-TEN", 10), CASHIER));
        assertEquals(0, orders.count());
        assertEquals(0, movements.count());
        assertEquals(20, products.findById(stocked.get(0).getId()).orElseThrow().getStock());
    }

    @Test
    @DisplayName("the same product on two lines is deducted twice")
    void sameProductOnTwoLines() {
        Long id = stocked.get(0).getId();
        var line = new SaleDtos.CreateSaleItemRequest(id, 3, null);
        sales.checkout(new SaleDtos.CreateSaleRequest(shiftId, "RCP-DUP", "ทดสอบ", "CASH",
                BigDecimal.valueOf(1000), null, null, null, List.of(line, line)), CASHIER);
        assertEquals(14, products.findById(id).orElseThrow().getStock());
    }
}
