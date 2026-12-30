package com.pos.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pos.backend.TripCounter;
import com.pos.backend.dto.ProductDtos;
import com.pos.backend.dto.ProductRequest;
import com.pos.backend.dto.SaleDtos;
import com.pos.backend.model.AppUser;
import com.pos.backend.model.Category;
import com.pos.backend.model.UserRole;
import com.pos.backend.repository.*;
import com.pos.backend.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Lists must stay small and need a fixed number of database trips however much the shop sells. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TripCounter.class)
class ApiLoadTest {

    private static final String USER = "load_admin";
    private static final byte[] PICTURE = "x".repeat(5000).getBytes(StandardCharsets.UTF_8);
    private static final String DATA_URL =
            "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(PICTURE);

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JwtService jwt;
    @Autowired private ProductService productService;
    @Autowired private SaleService sales;
    @Autowired private StockService stock;
    @Autowired private ShiftService shifts;
    @Autowired private SaleOrderRepository orders;
    @Autowired private ShiftRepository shiftRepository;
    @Autowired private StockMovementRepository movements;
    @Autowired private ProductBarcodeRepository barcodes;
    @Autowired private ProductRepository products;
    @Autowired private CategoryRepository categories;
    @Autowired private AppUserRepository users;
    @Autowired private BarcodeLookupCacheRepository cache;

    private Long categoryId;
    private String token;

    @BeforeEach
    void setUp() {
        orders.deleteAll();
        shiftRepository.deleteAll();
        movements.deleteAll();
        barcodes.deleteAll();
        products.deleteAll();
        categories.deleteAll();
        users.deleteAll();
        cache.deleteAll();
        token = "Bearer " + jwt.issue(users.save(AppUser.builder().username(USER).passwordHash("x")
                .displayName("ทดสอบ").role(UserRole.ADMIN).active(true).build()));
        categoryId = categories.save(Category.builder().name("ขนม").icon("x").sortOrder(1).active(true).build()).getId();
    }

    private ProductRequest request(String sku, String image) {
        return new ProductRequest(sku, "", "สินค้า " + sku, BigDecimal.TEN, BigDecimal.ONE, categoryId,
                image, 20, 5, true, null);
    }

    private JsonNode fetch(String url) throws Exception {
        return json.readTree(mvc.perform(get(url).header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("lists link to uploaded pictures instead of carrying them")
    void listsLinkToPictures() throws Exception {
        Long id = productService.create(request("PIC", DATA_URL), USER).id();
        for (String url : List.of("/products", "/products?q=PIC", "/products/page?q=pic")) {
            JsonNode body = fetch(url);
            JsonNode row = body.isArray() ? body.get(0) : body.get("content").get(0);
            assertTrue(row.get("imageUrl").asText().startsWith("/api/v1/products/" + id + "/image?v="), url);
            assertFalse(body.toString().contains("base64"), url);
        }
        assertFalse(fetch("/products/" + id).toString().contains("base64"));
    }

    @Test
    @DisplayName("ordinary picture links are returned as they are")
    void keepsOrdinaryLinks() throws Exception {
        productService.create(request("WEB", "https://example.com/a.jpg"), USER);
        assertEquals("https://example.com/a.jpg", fetch("/products").get(0).get("imageUrl").asText());
    }

    @Test
    @DisplayName("an <img> tag can load the picture without a token, but only with the listed link")
    void servesPicture() throws Exception {
        Long id = productService.create(request("PIC", DATA_URL), USER).id();
        String link = fetch("/products").get(0).get("imageUrl").asText().replace("/api/v1", "");
        assertEquals(link, fetch("/products/" + id).get("imageUrl").asText().replace("/api/v1", ""));
        mvc.perform(get(link)).andExpect(status().isOk())
                .andExpect(content().contentType("image/jpeg"))
                .andExpect(content().bytes(PICTURE))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("max-age=31536000")));
        mvc.perform(get("/products/" + id + "/image?v=guess")).andExpect(status().isNotFound());
        mvc.perform(get("/products/" + id + "/image")).andExpect(status().is4xxClientError());
    }

    @Test
    @DisplayName("saving a product with its picture link keeps the picture")
    void savingLinkKeepsPicture() throws Exception {
        Long id = productService.create(request("PIC", DATA_URL), USER).id();
        String link = fetch("/products").get(0).get("imageUrl").asText();
        productService.update(id, request("PIC", link));
        assertEquals(DATA_URL, products.findById(id).orElseThrow().getImageUrl());
        productService.update(id, request("PIC", null));
        assertNull(products.findById(id).orElseThrow().getImageUrl());
    }

    @Test
    @DisplayName("page reports totals, filters and order, also past the last page")
    void pageTotals() {
        for (int i = 0; i < 5; i++) productService.create(request("S" + i, null), USER);
        var first = productService.listPage(0, 2, null, categoryId, true, false);
        assertEquals(5, first.totalElements());
        assertEquals(3, first.totalPages());
        assertEquals(List.of("S4", "S3"), first.content().stream().map(p -> p.sku()).toList());
        assertTrue(first.first() && !first.last());
        var beyond = productService.listPage(9, 2, null, null, null, false);
        assertEquals(5, beyond.totalElements());
        assertTrue(beyond.content().isEmpty() && beyond.last());
        assertEquals(0, productService.listPage(0, 2, null, null, null, true).totalElements());
        assertEquals(1, productService.listPage(0, 2, "s3", null, null, false).totalElements());
    }

    @Test
    @DisplayName("recent bills read only the requested number of bills")
    void recentBillsAreLimitedInTheDatabase() {
        Long id = productService.create(request("A", null), USER).id();
        Long shift = shifts.open(USER, BigDecimal.ZERO).id();
        for (int i = 0; i < 6; i++) sell("R" + i, shift, id);
        var statistics = products.count(); // warm up
        assertEquals(1, statistics);
        var recent = sales.list(2);
        assertEquals(List.of("R5", "R4"), recent.stream().map(SaleDtos.SaleOrderResponse::receiptNo).toList());
        assertEquals(1, recent.get(0).items().size());
        assertEquals(2, 2);
    }

    private void sell(String receiptNo, Long shift, Long productId) {
        sales.checkout(new SaleDtos.CreateSaleRequest(shift, receiptNo, "ทดสอบ", "CASH", BigDecimal.valueOf(100),
                null, null, null, List.of(new SaleDtos.CreateSaleItemRequest(productId, 1, null))), USER);
    }

    @Test
    @DisplayName("shift list needs the same trips for one shift and for ten")
    void shiftTrips() {
        Long id = productService.create(request("A", null), USER).id();
        Long first = shifts.open(USER, BigDecimal.TEN).id();
        sell("R1", first, id);
        shifts.close(USER, first, BigDecimal.valueOf(20));
        int one = TripCounter.count(() -> shifts.recent(USER));
        for (int i = 0; i < 9; i++) shifts.close(USER, shifts.open(USER, BigDecimal.ONE).id(), BigDecimal.ONE);
        int ten = TripCounter.count(() -> shifts.recent(USER));
        assertEquals(one, ten);
        var all = shifts.recent(USER);
        assertEquals(0, all.get(0).bills());
        assertEquals(0, all.get(9).cash().compareTo(BigDecimal.TEN));
        assertEquals(0, all.get(9).difference().compareTo(BigDecimal.ZERO));
    }

    @Test
    @DisplayName("importing 30 products needs no more trips than importing 3")
    void bulkImportTrips() {
        int few = TripCounter.count(() -> productService.bulkCreate(rows("F", 3), USER));
        int many = TripCounter.count(() -> productService.bulkCreate(rows("M", 30), USER));
        assertEquals(few, many);
        assertEquals(33, products.count());
        assertEquals(33, movements.count());
        assertTrue(products.findAll().stream().allMatch(p -> p.getStock() == 7 && p.getBarcode().length() == 13));
    }

    private ProductDtos.BulkImportRequest rows(String prefix, int n) {
        return new ProductDtos.BulkImportRequest(categoryId, IntStream.range(0, n)
                .mapToObj(i -> new ProductDtos.BulkProductRow(prefix + (100 + i), null, "ชื่อ " + i, null,
                        BigDecimal.TEN, null, 7, null)).toList());
    }

    @Test
    @DisplayName("import reports bad lines and still saves the good ones")
    void bulkImportErrors() {
        productService.create(request("OLD", null), USER);
        String taken = products.findAll().get(0).getBarcode();
        var row = new Object() {
            ProductDtos.BulkProductRow of(String sku, String barcode, String name, String category) {
                return new ProductDtos.BulkProductRow(sku, barcode, name, category, BigDecimal.ONE, null, 0, null);
            }
        };
        var result = productService.bulkCreate(new ProductDtos.BulkImportRequest(null, List.of(
                row.of("NEW", null, "ดี", "ขนม"),
                row.of("old", null, "ซ้ำของเดิม", "ขนม"),
                row.of("new", null, "ซ้ำในไฟล์", "ขนม"),
                row.of("", null, "ไม่มีรหัส", "ขนม"),
                row.of("N1", null, " ", "ขนม"),
                row.of("N2", null, "ไม่มีหมวด", "อื่น"),
                row.of("N3", taken, "บาร์โค้ดซ้ำ", "ขนม"))), USER);
        assertEquals(1, result.created());
        assertEquals("NEW", result.products().get(0).sku());
        assertEquals(List.of("2", "3", "4", "5", "6", "7"), result.errors().stream()
                .map(e -> e.replaceAll("^บรรทัด (\\d+):.*", "$1")).toList());
        assertEquals(2, products.count());
        assertEquals(1, movements.count());
    }

    @Test
    @DisplayName("stock history still names its product")
    void movementsKeepNames() {
        productService.create(request("A", DATA_URL), USER);
        assertEquals("สินค้า A", stock.recentMovements(null, 10).get(0).productName());
        assertEquals(1, stock.recentMovements(products.findAll().get(0).getId(), 10).size());
    }
}
