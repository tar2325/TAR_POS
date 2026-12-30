package com.pos.backend.htdocs;

import com.pos.backend.exception.BusinessException;
import com.pos.backend.service.ShiftService.Summary;
import lombok.RequiredArgsConstructor;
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
import java.util.List;
import java.util.Optional;

@Service
@Profile("htdocs")
@RequiredArgsConstructor
public class HtdocsShiftService {

    private final JdbcTemplate jdbc;

    public Long resolveActiveUserId(String username) {
        List<Long> ids = jdbc.query(
                "SELECT id FROM users WHERE username = ? AND active = 1 LIMIT 1",
                (rs, i) -> rs.getLong("id"),
                username
        );
        if (ids.isEmpty()) {
            throw new BusinessException("ไม่พบพนักงานที่ใช้งานได้ (" + username + ")");
        }
        return ids.get(0);
    }

    public Long requireOpen(String username, Long shiftId) {
        Long userId = resolveActiveUserId(username);
        List<Long> rows = jdbc.query(
                "SELECT pos_session_id FROM pos_session WHERE pos_session_id = ? AND user_id = ? AND active = 1 AND close_datetime IS NULL FOR UPDATE",
                (rs, i) -> rs.getLong("pos_session_id"),
                shiftId, userId
        );
        if (rows.isEmpty()) {
            throw new BusinessException("กะนี้ปิดแล้วหรือไม่พบกะที่เปิดอยู่ กรุณาตรวจสอบกะอีกครั้ง");
        }
        return rows.get(0);
    }

    @Transactional(readOnly = true)
    public List<Summary> recent(String username) {
        Long userId = resolveActiveUserId(username);
        return jdbc.query(
                "SELECT pos_session_id, open_datetime, close_datetime, open_cash_amount, close_cash_amount " +
                        "FROM pos_session WHERE user_id = ? ORDER BY pos_session_id DESC LIMIT 10",
                (rs, i) -> buildSummary(
                        rs.getLong("pos_session_id"),
                        toLdt(rs.getTimestamp("open_datetime")),
                        toLdt(rs.getTimestamp("close_datetime")),
                        bd(rs.getDouble("open_cash_amount")),
                        rs.getObject("close_cash_amount") == null ? null : bd(rs.getDouble("close_cash_amount"))
                ),
                userId
        );
    }

    @Transactional(readOnly = true)
    public Optional<Summary> current(String username) {
        Long userId = resolveActiveUserId(username);
        List<Summary> rows = jdbc.query(
                "SELECT pos_session_id, open_datetime, close_datetime, open_cash_amount, close_cash_amount " +
                        "FROM pos_session WHERE user_id = ? AND active = 1 AND close_datetime IS NULL ORDER BY pos_session_id DESC LIMIT 1",
                (rs, i) -> buildSummary(
                        rs.getLong("pos_session_id"),
                        toLdt(rs.getTimestamp("open_datetime")),
                        toLdt(rs.getTimestamp("close_datetime")),
                        bd(rs.getDouble("open_cash_amount")),
                        rs.getObject("close_cash_amount") == null ? null : bd(rs.getDouble("close_cash_amount"))
                ),
                userId
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Transactional
    public Summary open(String username, BigDecimal openingAmount) {
        Long userId = resolveActiveUserId(username);
        Integer existing = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pos_session WHERE user_id = ? AND active = 1 AND close_datetime IS NULL",
                Integer.class, userId
        );
        if (existing != null && existing > 0) {
            throw new BusinessException("มีกะเปิดอยู่แล้ว");
        }

        int year = LocalDate.now().getYear();
        Integer yearCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pos_session WHERE pos_session_name LIKE ?",
                Integer.class, year + "/%"
        );
        String sessionName = year + "/" + ((yearCount != null ? yearCount : 0) + 1);

        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO pos_session (pos_session_name, user_id, open_datetime, open_cash_amount, active, updated_at) " +
                            "VALUES (?, ?, NOW(), ?, 1, NOW())",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, sessionName);
            ps.setLong(2, userId);
            ps.setDouble(3, openingAmount.doubleValue());
            return ps;
        }, kh);

        Long id = kh.getKey().longValue();
        return getById(id);
    }

    @Transactional
    public Summary close(String username, Long shiftId, BigDecimal countedAmount) {
        requireOpen(username, shiftId);
        jdbc.update(
                "UPDATE pos_session SET close_datetime = NOW(), close_cash_amount = ?, active = 0, updated_at = NOW() WHERE pos_session_id = ?",
                countedAmount.doubleValue(), shiftId
        );
        return getById(shiftId);
    }

    private Summary getById(Long shiftId) {
        return jdbc.queryForObject(
                "SELECT pos_session_id, open_datetime, close_datetime, open_cash_amount, close_cash_amount " +
                        "FROM pos_session WHERE pos_session_id = ?",
                (rs, i) -> buildSummary(
                        rs.getLong("pos_session_id"),
                        toLdt(rs.getTimestamp("open_datetime")),
                        toLdt(rs.getTimestamp("close_datetime")),
                        bd(rs.getDouble("open_cash_amount")),
                        rs.getObject("close_cash_amount") == null ? null : bd(rs.getDouble("close_cash_amount"))
                ),
                shiftId
        );
    }

    private Summary buildSummary(Long id, LocalDateTime openedAt, LocalDateTime closedAt,
                                 BigDecimal opening, BigDecimal counted) {
        Long bills = jdbc.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE pos_session_id = ? AND active = 1 AND type <> '0'",
                Long.class, id
        );
        BigDecimal cash = jdbc.queryForObject(
                """
                SELECT COALESCE(SUM(op.amount), 0)
                FROM order_payment op
                JOIN orders o ON o.order_id = op.order_id
                WHERE o.pos_session_id = ? AND o.active = 1 AND o.type <> '0' AND op.active = 1 AND op.payment_id = 1
                """,
                BigDecimal.class, id
        );
        BigDecimal transfer = jdbc.queryForObject(
                """
                SELECT COALESCE(SUM(op.amount), 0)
                FROM order_payment op
                JOIN orders o ON o.order_id = op.order_id
                WHERE o.pos_session_id = ? AND o.active = 1 AND o.type <> '0' AND op.active = 1 AND op.payment_id <> 1
                """,
                BigDecimal.class, id
        );

        BigDecimal safeCash = cash != null ? cash.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2);
        BigDecimal safeTransfer = transfer != null ? transfer.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2);
        BigDecimal expected = opening.add(safeCash).setScale(2, RoundingMode.HALF_UP);
        BigDecimal diff = counted == null ? null : counted.subtract(expected).setScale(2, RoundingMode.HALF_UP);

        return new Summary(
                id,
                openedAt,
                closedAt,
                opening,
                bills != null ? bills : 0L,
                safeCash,
                safeTransfer,
                expected,
                counted,
                diff
        );
    }

    private static LocalDateTime toLdt(Timestamp ts) {
        return ts != null ? ts.toLocalDateTime() : null;
    }

    private static BigDecimal bd(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }
}
