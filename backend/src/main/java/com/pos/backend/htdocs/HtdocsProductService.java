package com.pos.backend.htdocs;

import com.pos.backend.dto.BarcodeDto;
import com.pos.backend.dto.CategoryDtos;
import com.pos.backend.dto.ProductDtos;
import com.pos.backend.dto.ProductImage;
import com.pos.backend.dto.ProductRequest;
import com.pos.backend.dto.ProductResponse;
import com.pos.backend.exception.BusinessException;
import com.pos.backend.exception.NotFoundException;
import com.pos.backend.model.StockMovementType;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

@Service
@Profile("htdocs")
@RequiredArgsConstructor
public class HtdocsProductService {

    private final JdbcTemplate jdbc;
    private final HtdocsCategoryService categoryService;
    private final HtdocsStockService stockService;

    private static final String BASE_SELECT = """
            SELECT p.product_id, p.product_name, p.price, p.barcode, p.category_id,
                   p.stock_qty, p.current_average_cost, p.active,
                   COALESCE(o.out_of_stock_qty, 10) AS min_stock,
            """ + ProductImage.columns("p.image") + """

            FROM product p
            LEFT JOIN out_of_stock o ON o.product_id = p.product_id AND o.active = 1
            WHERE p.product_id > 2
            """;

    @Transactional(readOnly = true)
    public List<ProductResponse> list(String query) {
        Map<Long, List<BarcodeDto>> uomMap = loadAllExtraBarcodes();
        if (query == null || query.isBlank()) {
            return jdbc.query(BASE_SELECT + " ORDER BY p.product_id DESC",
                    (rs, i) -> mapRow(rs, uomMap));
        }
        String like = "%" + query.trim().toLowerCase() + "%";
        String sql = BASE_SELECT + """
                 AND (
                    LOWER(p.product_name) LIKE ?
                    OR LOWER(COALESCE(p.barcode, '')) LIKE ?
                    OR CONCAT('p', LPAD(p.product_id, 4, '0')) LIKE ?
                    OR EXISTS (
                        SELECT 1 FROM product_uom u
                        WHERE u.product_id = p.product_id AND u.active = 1 AND LOWER(COALESCE(u.barcode, '')) LIKE ?
                    )
                 )
                 ORDER BY p.product_id DESC
                """;
        return jdbc.query(sql, (rs, i) -> mapRow(rs, uomMap), like, like, like, like);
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
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(200, size));

        StringBuilder where = new StringBuilder(" WHERE p.product_id > 2");
        List<Object> params = new ArrayList<>();

        if (categoryId != null) {
            where.append(" AND p.category_id = ?");
            params.add(categoryId);
        }
        if (active != null) {
            where.append(" AND p.active = ?");
            params.add(active ? 1 : 0);
        }
        if (lowStock) {
            where.append(" AND p.active = 1 AND p.stock_qty <= COALESCE(o.out_of_stock_qty, 10)");
        }
        if (query != null && !query.isBlank()) {
            String like = "%" + query.trim().toLowerCase() + "%";
            where.append("""
                     AND (
                        LOWER(p.product_name) LIKE ?
                        OR LOWER(COALESCE(p.barcode, '')) LIKE ?
                        OR CONCAT('p', LPAD(p.product_id, 4, '0')) LIKE ?
                        OR EXISTS (
                            SELECT 1 FROM product_uom u
                            WHERE u.product_id = p.product_id AND u.active = 1 AND LOWER(COALESCE(u.barcode, '')) LIKE ?
                        )
                     )
                    """);
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }

        String fromJoin = " FROM product p LEFT JOIN out_of_stock o ON o.product_id = p.product_id AND o.active = 1";
        Long totalObj = jdbc.queryForObject(
                "SELECT COUNT(*)" + fromJoin + where,
                Long.class,
                params.toArray()
        );
        long total = totalObj != null ? totalObj : 0L;
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / safeSize);

        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(safeSize);
        pageParams.add((long) safePage * safeSize);

        String pageSql = """
                SELECT p.product_id, p.product_name, p.price, p.barcode, p.category_id,
                       p.stock_qty, p.current_average_cost, p.active,
                       COALESCE(o.out_of_stock_qty, 10) AS min_stock,
                """ + ProductImage.columns("p.image") + fromJoin + where + " ORDER BY p.product_id DESC LIMIT ? OFFSET ?";

        List<ProductResponse> rawRows = jdbc.query(pageSql, (rs, i) -> mapRow(rs, Map.of()), pageParams.toArray());
        if (!rawRows.isEmpty()) {
            Map<Long, List<BarcodeDto>> uomMap = loadExtraBarcodesForIds(
                    rawRows.stream().map(ProductResponse::id).toList()
            );
            rawRows = rawRows.stream()
                    .map(r -> new ProductResponse(
                            r.id(), r.sku(), r.barcode(), r.name(), r.price(), r.costPrice(),
                            r.categoryId(), r.imageUrl(), r.stock(), r.minStock(), r.active(),
                            uomMap.getOrDefault(r.id(), List.of())
                    ))
                    .toList();
        }

        return new ProductDtos.ProductPageResponse(
                rawRows,
                safePage,
                safeSize,
                total,
                totalPages,
                safePage == 0,
                totalPages == 0 || safePage >= totalPages - 1
        );
    }

    private Map<Long, List<BarcodeDto>> loadExtraBarcodesForIds(List<Long> productIds) {
        if (productIds.isEmpty()) return Map.of();
        String placeholders = String.join(",", Collections.nCopies(productIds.size(), "?"));
        Map<Long, List<BarcodeDto>> map = new HashMap<>();
        jdbc.query(
                "SELECT product_id, barcode, multiple_qty FROM product_uom WHERE active = 1 AND barcode IS NOT NULL AND barcode <> '' AND product_id IN (" + placeholders + ")",
                rs -> {
                    long pid = rs.getLong("product_id");
                    int qty = Math.max(1, (int) Math.round(rs.getDouble("multiple_qty")));
                    map.computeIfAbsent(pid, k -> new ArrayList<>())
                            .add(new BarcodeDto(rs.getString("barcode"), qty));
                },
                productIds.toArray()
        );
        return map;
    }

    @Transactional(readOnly = true)
    public ProductResponse get(Long id) {
        Map<Long, List<BarcodeDto>> uomMap = loadExtraBarcodesFor(id);
        List<ProductResponse> rows = jdbc.query(
                BASE_SELECT + " AND p.product_id = ?",
                (rs, i) -> mapRow(rs, uomMap),
                id
        );
        if (rows.isEmpty()) {
            throw new NotFoundException("ไม่พบสินค้า id: " + id);
        }
        return rows.get(0);
    }

    @Transactional(readOnly = true)
    public ProductResponse scan(String code) {
        String trimmed = code.trim();
        String sql = BASE_SELECT + """
                 AND p.active = 1
                 AND (
                    p.barcode = ?
                    OR EXISTS (
                        SELECT 1 FROM product_uom u
                        WHERE u.product_id = p.product_id AND u.active = 1 AND u.barcode = ?
                    )
                 )
                 LIMIT 1
                """;
        List<ProductResponse> rows = jdbc.query(sql, (rs, i) -> {
            long pid = rs.getLong("product_id");
            return mapRow(rs, loadExtraBarcodesFor(pid));
        }, trimmed, trimmed);
        if (rows.isEmpty()) {
            throw new NotFoundException("ไม่พบสินค้าบาร์โค้ด " + code);
        }
        return rows.get(0);
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> lowStock() {
        Map<Long, List<BarcodeDto>> uomMap = loadAllExtraBarcodes();
        return jdbc.query(
                BASE_SELECT + " AND p.active = 1 AND p.stock_qty <= COALESCE(o.out_of_stock_qty, 10) ORDER BY p.stock_qty ASC",
                (rs, i) -> mapRow(rs, uomMap)
        );
    }

    @Transactional
    public ProductResponse create(ProductRequest r, String username) {
        if (r.categoryId() != null) {
            categoryService.ensureExists(r.categoryId());
        }
        String barcode = (r.barcode() == null || r.barcode().isBlank())
                ? generateBarcode(r.sku())
                : r.barcode().trim();
        assertBarcodeFree(barcode, null);

        BigDecimal cost = r.costPrice() != null ? r.costPrice() : BigDecimal.ZERO;
        int active = (r.active() == null || r.active()) ? 1 : 0;
        String image = blankToNull(r.imageUrl());

        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO product (product_name, price, type, barcode, is_vat, category_id, image, stock_qty, current_average_cost, active, is_scale, created_at, updated_at) " +
                            "VALUES (?, ?, 'product', ?, '0', ?, ?, 0, ?, ?, '0', NOW(), NOW())",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, r.name().trim());
            ps.setBigDecimal(2, r.price());
            ps.setString(3, barcode);
            if (r.categoryId() != null) ps.setLong(4, r.categoryId());
            else ps.setNull(4, Types.INTEGER);
            if (image != null) ps.setString(5, image);
            else ps.setNull(5, Types.LONGVARCHAR);
            ps.setBigDecimal(6, cost);
            ps.setInt(7, active);
            return ps;
        }, kh);

        Long id = kh.getKey().longValue();

        int minStock = r.minStock() != null ? r.minStock() : 10;
        upsertMinStock(id, minStock);
        syncExtraBarcodes(id, r.extraBarcodes(), barcode, r.price());

        int initial = r.stock() != null ? r.stock() : 0;
        if (initial > 0) {
            stockService.apply(id, initial, StockMovementType.RECEIVE, "สต็อกเริ่มต้น", username);
        }

        return get(id);
    }

    @Transactional
    public ProductDtos.BulkImportResponse bulkCreate(ProductDtos.BulkImportRequest r, String username) {
        List<String> errors = new ArrayList<>();
        List<ProductResponse> createdProducts = new ArrayList<>();
        int lineNum = 1;

        if (r.rows() != null) {
            for (ProductDtos.BulkProductRow row : r.rows()) {
                try {
                    if (row.name() == null || row.name().isBlank()) {
                        errors.add("บรรทัด " + lineNum + ": ไม่ระบุชื่อสินค้า");
                        lineNum++;
                        continue;
                    }
                    Long categoryId = r.defaultCategoryId();
                    if (row.categoryName() != null && !row.categoryName().isBlank()) {
                        categoryId = categoryService.list().stream()
                                .filter(c -> c.name().equalsIgnoreCase(row.categoryName().trim()))
                                .map(CategoryDtos.Response::id)
                                .findFirst()
                                .orElse(r.defaultCategoryId());
                    }
                    ProductRequest req = new ProductRequest(
                            row.sku() != null && !row.sku().isBlank() ? row.sku().trim() : "BULK-" + lineNum,
                            row.barcode() != null ? row.barcode().trim() : "",
                            row.name().trim(),
                            row.price() != null ? row.price() : BigDecimal.ZERO,
                            row.costPrice() != null ? row.costPrice() : BigDecimal.ZERO,
                            categoryId,
                            null,
                            row.stock() != null ? row.stock() : 0,
                            row.minStock() != null ? row.minStock() : 10,
                            true,
                            List.of()
                    );
                    createdProducts.add(create(req, username));
                } catch (Exception e) {
                    errors.add("บรรทัด " + lineNum + ": " + e.getMessage());
                }
                lineNum++;
            }
        }
        return new ProductDtos.BulkImportResponse(createdProducts.size(), errors, createdProducts);
    }

    @Transactional
    public ProductResponse update(Long id, ProductRequest r) {
        ProductResponse existing = get(id);
        if (r.categoryId() != null) {
            categoryService.ensureExists(r.categoryId());
        }
        String barcode = (r.barcode() == null || r.barcode().isBlank())
                ? existing.barcode()
                : r.barcode().trim();
        if (barcode != null && !barcode.isBlank()) {
            assertBarcodeFree(barcode, id);
        }

        BigDecimal cost = r.costPrice() != null ? r.costPrice() : existing.costPrice();
        int active = r.active() != null ? (r.active() ? 1 : 0) : (Boolean.TRUE.equals(existing.active()) ? 1 : 0);
        // The client sends back the link it was given when the picture did not change.
        String image = ProductImage.isLinkOf(id, r.imageUrl()) ? rawImage(id) : blankToNull(r.imageUrl());

        jdbc.update(
                "UPDATE product SET product_name = ?, barcode = ?, price = ?, current_average_cost = ?, category_id = ?, image = ?, active = ?, updated_at = NOW() WHERE product_id = ?",
                r.name().trim(), barcode, r.price(), cost, r.categoryId(), image, active, id
        );

        if (r.minStock() != null) {
            upsertMinStock(id, r.minStock());
        }
        if (r.extraBarcodes() != null) {
            syncExtraBarcodes(id, r.extraBarcodes(), barcode, r.price());
        }

        return get(id);
    }

    @Transactional(readOnly = true)
    public ProductImage image(Long id, String key) {
        return ProductImage.open(rawImage(id), key);
    }

    private String rawImage(Long id) {
        List<String> rows = jdbc.query("SELECT image FROM product WHERE product_id = ?",
                (rs, i) -> rs.getString("image"), id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Transactional
    public void delete(Long id) {
        get(id);
        Integer refs = jdbc.queryForObject(
                "SELECT (SELECT COUNT(*) FROM order_lines WHERE product_id = ?) + (SELECT COUNT(*) FROM stock_move WHERE product_id = ?)",
                Integer.class, id, id);
        if (refs != null && refs > 0) {
            jdbc.update("UPDATE product SET active = 0, updated_at = NOW() WHERE product_id = ?", id);
        } else {
            jdbc.update("DELETE FROM out_of_stock WHERE product_id = ?", id);
            jdbc.update("DELETE FROM product_uom WHERE product_id = ?", id);
            jdbc.update("DELETE FROM product WHERE product_id = ?", id);
        }
    }

    private void upsertMinStock(Long productId, int minStock) {
        Integer existing = jdbc.queryForObject(
                "SELECT COUNT(*) FROM out_of_stock WHERE product_id = ?", Integer.class, productId);
        if (existing != null && existing > 0) {
            jdbc.update("UPDATE out_of_stock SET out_of_stock_qty = ?, active = 1, updated_at = NOW() WHERE product_id = ?",
                    minStock, productId);
        } else {
            jdbc.update("INSERT INTO out_of_stock (product_id, out_of_stock_qty, active, updated_at) VALUES (?, ?, 1, NOW())",
                    productId, minStock);
        }
    }

    private void syncExtraBarcodes(Long productId, List<BarcodeDto> extraBarcodes, String primaryBarcode, BigDecimal unitPrice) {
        if (extraBarcodes == null) return;
        Set<String> seen = new HashSet<>();
        if (primaryBarcode != null) seen.add(primaryBarcode);
        for (BarcodeDto dto : extraBarcodes) {
            String code = dto.barcode().trim();
            if (!seen.add(code)) {
                throw new BusinessException("บาร์โค้ด " + code + " ซ้ำในรายการ");
            }
            assertBarcodeFree(code, productId);
        }
        jdbc.update("UPDATE product_uom SET active = 0, updated_at = NOW() WHERE product_id = ?", productId);
        for (BarcodeDto dto : extraBarcodes) {
            int pack = dto.packQty() != null && dto.packQty() > 0 ? dto.packQty() : 1;
            double packPrice = unitPrice.multiply(BigDecimal.valueOf(pack)).doubleValue();
            jdbc.update(
                    "INSERT INTO product_uom (product_uom_name, product_id, multiple_qty, price, barcode, active, updated_at) " +
                            "VALUES (?, ?, ?, ?, ?, 1, NOW())",
                    "แพ็ค " + pack, productId, pack, packPrice, dto.barcode().trim()
            );
        }
    }

    private void assertBarcodeFree(String code, Long ownProductId) {
        String pSql = ownProductId == null
                ? "SELECT COUNT(*) FROM product WHERE barcode = ? AND active = 1 AND product_id > 2"
                : "SELECT COUNT(*) FROM product WHERE barcode = ? AND active = 1 AND product_id > 2 AND product_id <> ?";
        Integer pCnt = ownProductId == null
                ? jdbc.queryForObject(pSql, Integer.class, code)
                : jdbc.queryForObject(pSql, Integer.class, code, ownProductId);

        String uSql = ownProductId == null
                ? "SELECT COUNT(*) FROM product_uom WHERE barcode = ? AND active = 1"
                : "SELECT COUNT(*) FROM product_uom WHERE barcode = ? AND active = 1 AND product_id <> ?";
        Integer uCnt = ownProductId == null
                ? jdbc.queryForObject(uSql, Integer.class, code)
                : jdbc.queryForObject(uSql, Integer.class, code, ownProductId);

        if ((pCnt != null && pCnt > 0) || (uCnt != null && uCnt > 0)) {
            throw new BusinessException("บาร์โค้ด " + code + " ถูกใช้แล้ว");
        }
    }

    private Map<Long, List<BarcodeDto>> loadAllExtraBarcodes() {
        Map<Long, List<BarcodeDto>> map = new HashMap<>();
        jdbc.query(
                "SELECT product_id, barcode, multiple_qty FROM product_uom WHERE active = 1 AND barcode IS NOT NULL AND barcode <> ''",
                rs -> {
                    long pid = rs.getLong("product_id");
                    int qty = Math.max(1, (int) Math.round(rs.getDouble("multiple_qty")));
                    map.computeIfAbsent(pid, k -> new ArrayList<>())
                            .add(new BarcodeDto(rs.getString("barcode"), qty));
                });
        return map;
    }

    private Map<Long, List<BarcodeDto>> loadExtraBarcodesFor(Long productId) {
        List<BarcodeDto> list = jdbc.query(
                "SELECT barcode, multiple_qty FROM product_uom WHERE product_id = ? AND active = 1 AND barcode IS NOT NULL AND barcode <> ''",
                (rs, i) -> new BarcodeDto(rs.getString("barcode"), Math.max(1, (int) Math.round(rs.getDouble("multiple_qty")))),
                productId
        );
        return Map.of(productId, list);
    }

    private ProductResponse mapRow(java.sql.ResultSet rs, Map<Long, List<BarcodeDto>> uomMap) throws java.sql.SQLException {
        long id = rs.getLong("product_id");
        long catId = rs.getLong("category_id");
        if (rs.wasNull()) catId = 0L;
        String barcode = rs.getString("barcode");
        BigDecimal price = rs.getBigDecimal("price") != null ? rs.getBigDecimal("price") : BigDecimal.ZERO;
        BigDecimal cost = rs.getBigDecimal("current_average_cost") != null ? rs.getBigDecimal("current_average_cost") : BigDecimal.ZERO;
        int stock = (int) Math.round(rs.getDouble("stock_qty"));
        int minStock = (int) Math.round(rs.getDouble("min_stock"));

        return new ProductResponse(
                id,
                String.format("P%04d", id),
                barcode != null ? barcode : "",
                rs.getString("product_name"),
                price,
                cost,
                catId,
                ProductImage.url(id, rs.getString("image_link"), rs.getString("image_tag")),
                stock,
                minStock,
                rs.getInt("active") == 1,
                uomMap.getOrDefault(id, List.of())
        );
    }

    private String generateBarcode(String sku) {
        String digits = sku != null ? sku.replaceAll("\\D", "") : "";
        for (int attempt = 0; attempt < 50; attempt++) {
            String body = attempt == 0 && !digits.isEmpty()
                    ? String.format("%9s", digits.length() > 9 ? digits.substring(digits.length() - 9) : digits).replace(' ', '0')
                    : String.format("%09d", ThreadLocalRandom.current().nextInt(1_000_000_000));
            String code = "200" + body;
            code = code + ean13CheckDigit(code);
            Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM product WHERE barcode = ?", Integer.class, code);
            if (c == null || c == 0) return code;
        }
        throw new BusinessException("สร้างบาร์โค้ดไม่สำเร็จ กรุณาลองใหม่");
    }

    private static int ean13CheckDigit(String first12) {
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
