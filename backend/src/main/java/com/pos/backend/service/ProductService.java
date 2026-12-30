package com.pos.backend.service;

import com.pos.backend.dto.BarcodeDto;
import com.pos.backend.dto.CategoryDtos;
import com.pos.backend.dto.ProductDtos;
import com.pos.backend.dto.ProductImage;
import com.pos.backend.dto.ProductRequest;
import com.pos.backend.dto.ProductResponse;
import com.pos.backend.exception.BusinessException;
import com.pos.backend.exception.NotFoundException;
import com.pos.backend.model.Category;
import com.pos.backend.model.Product;
import com.pos.backend.model.ProductBarcode;
import com.pos.backend.model.StockMovementType;
import com.pos.backend.repository.ProductListQuery;
import com.pos.backend.repository.ProductRepository;
import com.pos.backend.repository.StockMovementRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

@Service
@RequiredArgsConstructor
public class ProductService {

    private final ProductRepository productRepository;
    private final StockMovementRepository movementRepository;
    private final CategoryService categoryService;
    private final StockService stockService;
    private final com.pos.backend.repository.BarcodeLookupCacheRepository cacheRepository;
    private final ProductListQuery lists;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public List<ProductResponse> list(String query) {
        return query == null || query.isBlank() ? lists.all() : lists.search(query);
    }

    @Transactional(readOnly = true)
    public ProductDtos.ProductPageResponse listPage(
            int page,
            int size,
            String query,
            Long categoryId,
            Boolean active,
            boolean lowStock
    ) {
        return lists.page(Math.max(0, page), Math.max(1, Math.min(200, size)), query, categoryId, active, lowStock);
    }

    @Transactional(readOnly = true)
    public ProductImage image(Long id, String key) {
        return ProductImage.open(productRepository.findImageById(id).orElse(null), key);
    }

    @Transactional(readOnly = true)
    public ProductResponse get(Long id) {
        return ProductResponse.from(find(id));
    }

    /** Scanner lookup. Only active products can be sold. */
    @Transactional(readOnly = true)
    public ProductResponse scan(String code) {
        return productRepository.findByAnyBarcode(code.trim())
                .filter(Product::getActive)
                .map(ProductResponse::from)
                .orElseThrow(() -> new NotFoundException("ไม่พบสินค้าบาร์โค้ด " + code));
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> lowStock() {
        return lists.lowStock();
    }

    @Transactional
    public ProductResponse create(ProductRequest r, String username) {
        String sku = r.sku().trim();
        if (productRepository.existsBySkuIgnoreCase(sku)) {
            throw new BusinessException("SKU \"" + sku + "\" ถูกใช้แล้ว");
        }
        String barcode = r.barcode() == null || r.barcode().isBlank()
                ? generateBarcode(sku, code -> !productRepository.findIdsUsingBarcode(code).isEmpty())
                : r.barcode().trim();
        if (r.barcode() != null && !r.barcode().isBlank()) {
            assertBarcodeFree(barcode, null); // a generated one was just checked
        }

        Product p = Product.builder()
                .sku(sku)
                .barcode(barcode)
                .name(r.name().trim())
                .price(r.price())
                .costPrice(r.costPrice() == null ? BigDecimal.ZERO : r.costPrice())
                .category(categoryService.find(r.categoryId()))
                .imageUrl(blankToNull(r.imageUrl()))
                .stock(0)
                .minStock(r.minStock() == null ? 0 : r.minStock())
                .active(r.active() == null || r.active())
                .build();
        applyExtraBarcodes(p, r.extraBarcodes(), barcode);
        p = productRepository.save(p);

        int initial = r.stock() == null ? 0 : r.stock();
        if (initial > 0) {
            entityManager.flush();
            entityManager.detach(p); // applyAll writes the stock itself
            stockService.applyAll(List.of(new StockService.StockChange(p, initial)),
                    StockMovementType.RECEIVE, "สต็อกเริ่มต้น", username);
        }
        learnToCache(p);
        return ProductResponse.from(p);
    }

    /**
     * Checks every line against data loaded once, then writes the good lines in batches, so the
     * number of database round trips does not depend on the size of the file.
     */
    @Transactional
    public ProductDtos.BulkImportResponse bulkCreate(ProductDtos.BulkImportRequest r, String username) {
        List<ProductDtos.BulkProductRow> rows = r.rows() == null ? List.of() : r.rows();
        List<String> errors = new ArrayList<>();
        Map<String, Long> categoryByName = new HashMap<>();
        Map<Long, String> categoryNames = new HashMap<>();
        for (CategoryDtos.Response c : categoryService.list()) {
            categoryByName.put(c.name().toLowerCase(), c.id());
            categoryNames.put(c.id(), c.name());
        }
        Set<String> usedSkus = new HashSet<>(jdbc.queryForList("SELECT lower(sku) FROM products", String.class));
        Set<String> usedBarcodes = new HashSet<>(jdbc.queryForList(
                "SELECT barcode FROM products UNION ALL SELECT barcode FROM product_barcodes", String.class));

        List<Product> accepted = new ArrayList<>();
        Map<String, Integer> initialStock = new HashMap<>();
        int line = 0;
        for (ProductDtos.BulkProductRow row : rows) {
            line++;
            try {
                Product p = toProduct(row, r.defaultCategoryId(), categoryByName, categoryNames, usedSkus, usedBarcodes);
                usedSkus.add(p.getSku().toLowerCase());
                usedBarcodes.add(p.getBarcode());
                accepted.add(p);
                initialStock.put(p.getSku(), row.stock() == null ? 0 : row.stock());
            } catch (BusinessException e) {
                errors.add("บรรทัด " + line + ": " + e.getMessage());
            }
        }
        if (!accepted.isEmpty()) {
            insertAll(accepted);
            stockService.applyAll(accepted.stream().filter(p -> initialStock.get(p.getSku()) > 0)
                            .map(p -> new StockService.StockChange(p, initialStock.get(p.getSku()))).toList(),
                    StockMovementType.RECEIVE, "สต็อกเริ่มต้น", username);
        }
        return new ProductDtos.BulkImportResponse(accepted.size(), errors,
                accepted.stream().map(p -> ProductResponse.from(p, List.of())).toList());
    }

    private Product toProduct(ProductDtos.BulkProductRow row, Long defaultCategoryId, Map<String, Long> categoryByName,
                              Map<Long, String> categoryNames, Set<String> usedSkus, Set<String> usedBarcodes) {
        if (row.sku() == null || row.sku().isBlank()) throw new BusinessException("ไม่ระบุ SKU");
        String sku = row.sku().trim();
        if (usedSkus.contains(sku.toLowerCase())) throw new BusinessException("SKU \"" + sku + "\" ซ้ำ");
        if (row.name() == null || row.name().isBlank()) throw new BusinessException("ไม่ระบุชื่อสินค้า");

        Long categoryId = row.categoryName() == null || row.categoryName().isBlank() ? defaultCategoryId
                : categoryByName.getOrDefault(row.categoryName().trim().toLowerCase(), defaultCategoryId);
        if (categoryId == null || !categoryNames.containsKey(categoryId)) {
            throw new BusinessException("ไม่พบหมวดหมู่และไม่ได้เลือกหมวดหมู่เริ่มต้น");
        }
        BigDecimal price = row.price() == null ? BigDecimal.ZERO : row.price();
        BigDecimal cost = row.costPrice() == null ? BigDecimal.ZERO : row.costPrice();
        int stock = row.stock() == null ? 0 : row.stock();
        String name = row.name().trim();
        // One bad value would cancel the whole batch, so check what the database would reject.
        if (sku.length() > 50 || name.length() > 255 || stock < 0 || !isMoney(price) || !isMoney(cost)) {
            throw new BusinessException("ข้อมูลไม่ถูกต้อง (ตรวจความยาวรหัส/ชื่อ ราคา ทุน และสต็อก)");
        }
        String barcode = row.barcode() == null ? "" : row.barcode().trim();
        if (barcode.isEmpty()) {
            barcode = generateBarcode(sku, usedBarcodes::contains);
        } else if (barcode.length() > 64 || usedBarcodes.contains(barcode)) {
            throw new BusinessException("บาร์โค้ด " + barcode + " ถูกใช้แล้วหรือยาวเกินไป");
        }
        return Product.builder().sku(sku).barcode(barcode).name(name).price(price).costPrice(cost)
                .category(Category.builder().id(categoryId).name(categoryNames.get(categoryId)).build())
                .stock(0).minStock(row.minStock() == null ? 10 : row.minStock()).active(true).build();
    }

    private static boolean isMoney(BigDecimal value) {
        return value.signum() >= 0 && value.compareTo(new BigDecimal("10000000000")) < 0;
    }

    private void insertAll(List<Product> products) {
        LocalDateTime now = LocalDateTime.now();
        jdbc.batchUpdate("""
                INSERT INTO products (sku, barcode, name, price, cost_price, category_id, stock, min_stock, active,
                                      created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 0, ?, true, ?, ?)
                """, products.stream().map(p -> new Object[]{p.getSku(), p.getBarcode(), p.getName(), p.getPrice(),
                p.getCostPrice(), p.getCategory().getId(), p.getMinStock(), now, now}).toList(),
                new int[]{Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.NUMERIC, Types.NUMERIC, Types.BIGINT,
                        Types.INTEGER, Types.TIMESTAMP, Types.TIMESTAMP});
        Map<String, Long> ids = new HashMap<>();
        new NamedParameterJdbcTemplate(jdbc).query("SELECT id, sku FROM products WHERE sku IN (:skus)",
                Map.of("skus", products.stream().map(Product::getSku).toList()),
                rs -> { ids.put(rs.getString("sku"), rs.getLong("id")); });
        products.forEach(p -> p.setId(ids.get(p.getSku())));

        // Teach the barcode lookup, as create() does for a single product.
        List<Object[]> codes = products.stream().map(p -> new Object[]{p.getBarcode()}).toList();
        jdbc.batchUpdate("DELETE FROM barcode_lookup_cache WHERE barcode = ?", codes);
        jdbc.batchUpdate("""
                INSERT INTO barcode_lookup_cache
                    (barcode, status, name, category_hint, source, confidence, fetched_at, expires_at)
                VALUES (?, 'FOUND', ?, ?, 'MANUAL', 100, ?, ?)
                """, products.stream().map(p -> new Object[]{p.getBarcode(), p.getName(), p.getCategory().getName(),
                now, now.plusYears(1)}).toList());
    }

    @Transactional
    public ProductResponse update(Long id, ProductRequest r) {
        Product p = find(id);
        String sku = r.sku().trim();
        if (!p.getSku().equalsIgnoreCase(sku) && productRepository.existsBySkuIgnoreCase(sku)) {
            throw new BusinessException("SKU \"" + sku + "\" ถูกใช้แล้ว");
        }
        String barcode = r.barcode() == null || r.barcode().isBlank() ? p.getBarcode() : r.barcode().trim();
        assertBarcodeFree(barcode, p.getId());

        p.setSku(sku);
        p.setBarcode(barcode);
        p.setName(r.name().trim());
        p.setPrice(r.price());
        if (r.costPrice() != null) {
            p.setCostPrice(r.costPrice());
        }
        p.setCategory(categoryService.find(r.categoryId()));
        if (!ProductImage.isLinkOf(id, r.imageUrl())) {
            p.setImageUrl(blankToNull(r.imageUrl()));
        }
        if (r.minStock() != null) {
            p.setMinStock(r.minStock());
        }
        if (r.active() != null) {
            p.setActive(r.active());
        }
        // stock is intentionally NOT updated here: it only changes through StockService.
        if (r.extraBarcodes() != null) {
            applyExtraBarcodes(p, r.extraBarcodes(), barcode);
        }
        Product saved = productRepository.save(p);
        learnToCache(saved);
        return ProductResponse.from(saved);
    }

    private void learnToCache(Product p) {
        try {
            cacheRepository.save(com.pos.backend.model.BarcodeLookupCache.builder()
                    .barcode(p.getBarcode())
                    .status("FOUND")
                    .name(p.getName())
                    .imageUrl(p.getImageUrl())
                    .categoryHint(p.getCategory() != null ? p.getCategory().getName() : null)
                    .source("MANUAL")
                    .confidence(100)
                    .fetchedAt(java.time.LocalDateTime.now())
                    .expiresAt(java.time.LocalDateTime.now().plusYears(1))
                    .build());
        } catch (Exception ignored) {
        }
    }

    /** Products with history are deactivated (receipts/ledger must stay intact); others are removed. */
    @Transactional
    public void delete(Long id) {
        Product p = find(id);
        if (movementRepository.existsByProductId(id)) {
            p.setActive(false);
            productRepository.save(p);
        } else {
            productRepository.delete(p);
        }
    }

    private Product find(Long id) {
        return productRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("ไม่พบสินค้า id: " + id));
    }

    private void applyExtraBarcodes(Product p, List<BarcodeDto> dtos, String primary) {
        List<BarcodeDto> wanted = dtos == null ? List.of() : dtos;
        Set<String> seen = new HashSet<>();
        seen.add(primary);
        for (BarcodeDto d : wanted) {
            String code = d.barcode().trim();
            if (!seen.add(code)) {
                throw new BusinessException("บาร์โค้ด " + code + " ซ้ำในรายการ");
            }
            assertBarcodeFree(code, p.getId());
        }
        Set<String> wantedCodes = new HashSet<>();
        wanted.forEach(d -> wantedCodes.add(d.barcode().trim()));
        p.getExtraBarcodes().removeIf(b -> !wantedCodes.contains(b.getBarcode()));
        for (BarcodeDto d : wanted) {
            String code = d.barcode().trim();
            int pack = d.packQty() == null ? 1 : d.packQty();
            ProductBarcode existing = p.getExtraBarcodes().stream()
                    .filter(b -> b.getBarcode().equals(code)).findFirst().orElse(null);
            if (existing != null) {
                existing.setPackQty(pack);
            } else {
                p.getExtraBarcodes().add(ProductBarcode.builder().product(p).barcode(code).packQty(pack).build());
            }
        }
    }

    /** A code may not exist as another product's primary barcode or as anyone else's extra barcode. */
    private void assertBarcodeFree(String code, Long ownProductId) {
        if (productRepository.findIdsUsingBarcode(code).stream().anyMatch(id -> !id.equals(ownProductId))) {
            throw new BusinessException("บาร์โค้ด " + code + " ถูกใช้แล้ว");
        }
    }

    /** Internal EAN-13 (prefix 200 = in-store use) derived from SKU digits, random fallback. */
    private String generateBarcode(String sku, Predicate<String> taken) {
        String digits = sku.replaceAll("\\D", "");
        for (int attempt = 0; attempt < 50; attempt++) {
            String body = attempt == 0 && !digits.isEmpty()
                    ? String.format("%9s", digits.length() > 9 ? digits.substring(digits.length() - 9) : digits).replace(' ', '0')
                    : String.format("%09d", ThreadLocalRandom.current().nextInt(1_000_000_000));
            String code = "200" + body;
            code = code + ean13CheckDigit(code);
            if (!taken.test(code)) {
                return code;
            }
        }
        throw new BusinessException("สร้างบาร์โค้ดไม่สำเร็จ กรุณาลองใหม่");
    }

    static int ean13CheckDigit(String first12) {
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            int d = first12.charAt(i) - '0';
            sum += (i % 2 == 0) ? d : d * 3;
        }
        return (10 - (sum % 10)) % 10;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
