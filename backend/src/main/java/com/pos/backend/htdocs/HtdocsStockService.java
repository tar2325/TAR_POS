package com.pos.backend.htdocs;

import com.pos.backend.dto.StockDtos;
import com.pos.backend.exception.BusinessException;
import com.pos.backend.exception.NotFoundException;
import com.pos.backend.model.StockMovementType;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

@Service
@Profile("htdocs")
@RequiredArgsConstructor
public class HtdocsStockService {

    private final JdbcTemplate jdbc;

    @Transactional
    public void apply(Long productId, int delta, StockMovementType type, String note, String username) {
        applyWithRef(productId, delta, "TAR_POS:" + type.name(), note != null && !note.isBlank() ? note : username);
    }

    @Transactional
    public void applyWithRef(Long productId, int delta, String refType, String refId) {
        if (delta == 0) {
            throw new BusinessException("จำนวนต้องไม่เป็นศูนย์");
        }
        List<Object[]> rows = jdbc.query(
                "SELECT product_name, stock_qty FROM product WHERE product_id = ? FOR UPDATE",
                (rs, i) -> new Object[]{rs.getString("product_name"), rs.getDouble("stock_qty")},
                productId
        );
        if (rows.isEmpty()) {
            throw new NotFoundException("ไม่พบสินค้า id: " + productId);
        }

        String name = (String) rows.get(0)[0];
        double before = (double) rows.get(0)[1];
        double after = before + delta;
        if (after < 0) {
            throw new BusinessException("สต็อกไม่พอ (" + name + " คงเหลือ " + (int) Math.floor(before) + ")");
        }

        jdbc.update("UPDATE product SET stock_qty = ?, updated_at = NOW() WHERE product_id = ?", after, productId);

        String safeRefId = refId != null ? (refId.length() > 190 ? refId.substring(0, 190) : refId) : "";
        jdbc.update(
                "INSERT INTO stock_move (product_id, ref_type, ref_id, qty, create_datetime, updated_at, active) " +
                        "VALUES (?, ?, ?, ?, NOW(), NOW(), 1)",
                productId, refType, safeRefId, delta
        );
    }

    @Transactional(readOnly = true)
    public List<StockDtos.MovementResponse> recentMovements(Long productId, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 500);
        String sql = """
                SELECT m.stock_move_id, m.product_id, p.product_name, p.stock_qty,
                       m.ref_type, m.ref_id, m.qty, m.create_datetime
                FROM stock_move m
                JOIN product p ON p.product_id = m.product_id
                WHERE m.active = 1
                """ + (productId != null ? " AND m.product_id = ? " : "") + """
                ORDER BY m.create_datetime DESC, m.stock_move_id DESC
                LIMIT ?
                """;

        Object[] params = productId != null ? new Object[]{productId, safeLimit} : new Object[]{safeLimit};
        return jdbc.query(sql, (rs, i) -> {
            int qty = rs.getInt("qty");
            int currentStock = (int) Math.round(rs.getDouble("stock_qty"));
            String refType = rs.getString("ref_type");
            String refId = rs.getString("ref_id");
            Timestamp ts = rs.getTimestamp("create_datetime");
            LocalDateTime createdAt = ts != null ? ts.toLocalDateTime() : LocalDateTime.now();

            return new StockDtos.MovementResponse(
                    rs.getLong("stock_move_id"),
                    rs.getLong("product_id"),
                    rs.getString("product_name"),
                    mapRefType(refType, qty),
                    qty,
                    Math.max(0, currentStock - qty),
                    currentStock,
                    refId,
                    "htdocs",
                    createdAt
            );
        }, params);
    }

    private static StockMovementType mapRefType(String refType, int qty) {
        if (refType == null) return qty > 0 ? StockMovementType.RECEIVE : StockMovementType.ADJUST;
        if (refType.startsWith("TAR_POS:")) {
            try {
                return StockMovementType.valueOf(refType.substring("TAR_POS:".length()));
            } catch (IllegalArgumentException ignored) {
            }
        }
        String lower = refType.toLowerCase();
        if (lower.contains("orders")) {
            return qty < 0 ? StockMovementType.SALE : StockMovementType.REFUND;
        }
        if (lower.contains("purchase")) {
            return StockMovementType.RECEIVE;
        }
        return StockMovementType.ADJUST;
    }
}
