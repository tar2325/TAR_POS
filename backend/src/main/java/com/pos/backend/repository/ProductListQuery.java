package com.pos.backend.repository;

import com.pos.backend.dto.BarcodeDto;
import com.pos.backend.dto.ProductDtos;
import com.pos.backend.dto.ProductImage;
import com.pos.backend.dto.ProductResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/**
 * Product lists in plain SQL: the entity would read every picture out of the database.
 * Each list costs two queries, one for the products and one for their extra barcodes.
 */
@Repository
@RequiredArgsConstructor
public class ProductListQuery {

    private static final String COLUMNS = """
            p.id, p.sku, p.barcode, p.name, p.price, p.cost_price, p.category_id, p.stock, p.min_stock, p.active,
            """ + ProductImage.columns("p.image_url");

    private static final String MATCHES = """
            (lower(p.name) LIKE :q OR lower(p.sku) LIKE :q OR lower(p.barcode) LIKE :q
             OR EXISTS (SELECT 1 FROM product_barcodes b WHERE b.product_id = p.id AND lower(b.barcode) LIKE :q))
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public List<ProductResponse> all() {
        return withBarcodes(jdbc.query("SELECT " + COLUMNS + " FROM products p ORDER BY p.id DESC", ProductListQuery::row));
    }

    public List<ProductResponse> search(String query) {
        return withBarcodes(jdbc.query(
                "SELECT " + COLUMNS + " FROM products p WHERE " + MATCHES + " ORDER BY p.name",
                Map.of("q", like(query)), ProductListQuery::row));
    }

    public List<ProductResponse> lowStock() {
        return withBarcodes(jdbc.query("SELECT " + COLUMNS
                + " FROM products p WHERE p.active = true AND p.stock <= p.min_stock ORDER BY p.stock, p.name",
                ProductListQuery::row));
    }

    public ProductDtos.ProductPageResponse page(int page, int size, String query, Long categoryId, Boolean active,
                                                boolean lowStock) {
        List<String> where = new ArrayList<>(List.of("1 = 1"));
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("size", size).addValue("offset", (long) page * size);
        if (categoryId != null) {
            where.add("p.category_id = :categoryId");
            params.addValue("categoryId", categoryId);
        }
        if (active != null) {
            where.add("p.active = :active");
            params.addValue("active", active);
        }
        if (lowStock) {
            where.add("p.active = true AND p.stock <= p.min_stock");
        }
        if (query != null && !query.isBlank()) {
            where.add(MATCHES);
            params.addValue("q", like(query));
        }
        String from = " FROM products p WHERE " + String.join(" AND ", where);

        long[] total = {0};
        List<ProductResponse> rows = jdbc.query(
                "SELECT " + COLUMNS + ", COUNT(*) OVER () AS total" + from
                        + " ORDER BY p.id DESC LIMIT :size OFFSET :offset",
                params, (rs, i) -> {
                    total[0] = rs.getLong("total");
                    return row(rs, i);
                });
        if (rows.isEmpty() && page > 0) {
            total[0] = Objects.requireNonNullElse(
                    jdbc.queryForObject("SELECT COUNT(*)" + from, params, Long.class), 0L);
        }
        int totalPages = (int) ((total[0] + size - 1) / size);
        return new ProductDtos.ProductPageResponse(withBarcodes(rows), page, size, total[0], totalPages,
                page == 0, page >= totalPages - 1);
    }

    private List<ProductResponse> withBarcodes(List<ProductResponse> rows) {
        if (rows.isEmpty()) return rows;
        Map<Long, List<BarcodeDto>> extra = new HashMap<>();
        jdbc.query("SELECT product_id, barcode, pack_qty FROM product_barcodes WHERE product_id IN (:ids) ORDER BY id",
                Map.of("ids", rows.stream().map(ProductResponse::id).toList()),
                rs -> {
                    extra.computeIfAbsent(rs.getLong("product_id"), k -> new ArrayList<>())
                            .add(new BarcodeDto(rs.getString("barcode"), rs.getInt("pack_qty")));
                });
        return rows.stream().map(r -> r.withExtraBarcodes(extra.getOrDefault(r.id(), List.of()))).toList();
    }

    private static ProductResponse row(ResultSet rs, int i) throws SQLException {
        long id = rs.getLong("id");
        return new ProductResponse(id, rs.getString("sku"), rs.getString("barcode"), rs.getString("name"),
                rs.getBigDecimal("price"), rs.getBigDecimal("cost_price"), rs.getLong("category_id"),
                ProductImage.url(id, rs.getString("image_link"), rs.getString("image_tag")),
                rs.getInt("stock"), rs.getInt("min_stock"), rs.getBoolean("active"), List.of());
    }

    private static String like(String query) {
        return "%" + query.trim().toLowerCase() + "%";
    }
}
