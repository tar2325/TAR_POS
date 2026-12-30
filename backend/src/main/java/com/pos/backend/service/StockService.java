package com.pos.backend.service;

import com.pos.backend.dto.StockDtos;
import com.pos.backend.exception.BusinessException;
import com.pos.backend.exception.NotFoundException;
import com.pos.backend.model.Category;
import com.pos.backend.model.Product;
import com.pos.backend.model.StockMovement;
import com.pos.backend.model.StockMovementType;
import com.pos.backend.repository.ProductRepository;
import com.pos.backend.repository.StockMovementRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.*;

/**
 * The only place allowed to change {@link Product#getStock()}. Every change writes a ledger row
 * in the same transaction, and the product row is locked so concurrent sales cannot oversell.
 */
@Service
@RequiredArgsConstructor
public class StockService {

    private final ProductRepository productRepository;
    private final StockMovementRepository movementRepository;
    private final JdbcTemplate jdbc;

    /** The product must be locked by {@link #lockAll} or inserted in this transaction, and not managed by Hibernate. */
    public record StockChange(Product product, int delta) {}

    /**
     * Locks every product of a bill with a single query, in id order so two bills sharing products
     * cannot deadlock. The products are plain copies without their picture, not managed entities.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<Long, Product> lockAll(Collection<Long> productIds) {
        Set<Long> ids = new TreeSet<>(productIds);
        Map<Long, Product> locked = new HashMap<>();
        jdbc.query("""
                SELECT p.id, p.sku, p.barcode, p.name, p.price, p.cost_price, p.stock, p.active, p.category_id,
                       (SELECT c.name FROM categories c WHERE c.id = p.category_id) AS category_name
                FROM products p WHERE p.id IN (%s) ORDER BY p.id FOR UPDATE
                """.formatted(String.join(",", Collections.nCopies(ids.size(), "?"))),
                rs -> {
                    locked.put(rs.getLong("id"), Product.builder()
                            .id(rs.getLong("id"))
                            .sku(rs.getString("sku"))
                            .barcode(rs.getString("barcode"))
                            .name(rs.getString("name"))
                            .price(rs.getBigDecimal("price"))
                            .costPrice(rs.getBigDecimal("cost_price"))
                            .stock(rs.getInt("stock"))
                            .active(rs.getBoolean("active"))
                            .category(Category.builder().id(rs.getLong("category_id"))
                                    .name(rs.getString("category_name")).build())
                            .build());
                }, ids.toArray());
        for (Long id : productIds) {
            if (!locked.containsKey(id)) throw new NotFoundException("ไม่พบสินค้า id: " + id);
        }
        return locked;
    }

    /**
     * Same rules as {@link #apply} for a whole bill, in two JDBC batches: Hibernate cannot batch
     * inserts with IDENTITY ids, its product update would resend the picture, and the cloud
     * database is a slow round trip away.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyAll(List<StockChange> changes, StockMovementType type, String note, String username) {
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        List<Object[]> rows = new ArrayList<>();
        List<Object[]> stocks = new ArrayList<>();
        if (changes.isEmpty()) return;
        for (StockChange change : changes) {
            Product product = change.product();
            int before = product.getStock();
            int after = stockAfter(product, change.delta());
            product.setStock(after);
            stocks.add(new Object[]{after, now, product.getId()});
            rows.add(new Object[]{product.getId(), type.name(), change.delta(), before, after, note, username, now});
        }
        jdbc.batchUpdate("UPDATE products SET stock = ?, updated_at = ? WHERE id = ?", stocks,
                new int[]{Types.INTEGER, Types.TIMESTAMP, Types.BIGINT});
        jdbc.batchUpdate("""
                INSERT INTO stock_movements
                    (product_id, type, quantity, stock_before, stock_after, note, created_by, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, rows, new int[]{Types.BIGINT, Types.VARCHAR, Types.INTEGER, Types.INTEGER, Types.INTEGER,
                Types.VARCHAR, Types.VARCHAR, Types.TIMESTAMP});
    }

    private static int stockAfter(Product product, int delta) {
        if (delta == 0) {
            throw new BusinessException("จำนวนต้องไม่เป็นศูนย์");
        }
        int after = product.getStock() + delta;
        if (after < 0) {
            throw new BusinessException("สต็อกไม่พอ (" + product.getName() + " คงเหลือ " + product.getStock() + ")");
        }
        return after;
    }

    @Transactional
    public StockMovement apply(Long productId, int delta, StockMovementType type, String note, String username) {
        if (delta == 0) {
            throw new BusinessException("จำนวนต้องไม่เป็นศูนย์");
        }
        Product product = productRepository.findByIdForUpdate(productId)
                .orElseThrow(() -> new NotFoundException("ไม่พบสินค้า id: " + productId));

        int before = product.getStock();
        int after = stockAfter(product, delta);
        product.setStock(after);
        productRepository.save(product);

        return movementRepository.save(StockMovement.builder()
                .product(product)
                .type(type)
                .quantity(delta)
                .stockBefore(before)
                .stockAfter(after)
                .note(note)
                .createdBy(username)
                .build());
    }

    @Transactional(readOnly = true)
    public List<StockDtos.MovementResponse> recentMovements(Long productId, int limit) {
        PageRequest page = PageRequest.of(0, Math.min(Math.max(limit, 1), 500));
        return movementRepository.findRecent(productId, page);
    }
}
