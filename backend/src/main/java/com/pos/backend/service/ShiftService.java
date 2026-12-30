package com.pos.backend.service;

import com.pos.backend.exception.BusinessException;
import com.pos.backend.model.CashierShift;
import com.pos.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Service @RequiredArgsConstructor
public class ShiftService {
    private final ShiftRepository shifts;
    private final AppUserRepository users;
    private final SaleOrderRepository orders;

    public record Summary(Long id, LocalDateTime openedAt, LocalDateTime closedAt,
                          BigDecimal opening, long bills, BigDecimal cash, BigDecimal transfer,
                          BigDecimal expected, BigDecimal counted, BigDecimal difference) {}

    private Summary summary(CashierShift shift) {
        var sums = orders.totals(shift.getId());
        var expected = shift.getOpening().add(sums.getCash());
        var counted = shift.getCounted();
        return new Summary(shift.getId(), shift.getOpenedAt(), shift.getClosedAt(), shift.getOpening(),
                sums.getBills(), sums.getCash(), sums.getTransfer(), expected, counted,
                counted == null ? null : counted.subtract(expected));
    }

    // Serialize open, checkout and close per cashier, including across browser tabs.
    private void lock(String username) {
        users.findLockedByUsername(username).filter(u -> Boolean.TRUE.equals(u.getActive()))
                .orElseThrow(() -> new BusinessException("ไม่พบพนักงานที่ใช้งานได้"));
    }

    public CashierShift requireOpen(String username, Long id) {
        lock(username);
        return shifts.findByCashierAndClosedAtIsNull(username).filter(s -> s.getId().equals(id))
                .orElseThrow(() -> new BusinessException("กะนี้ปิดแล้ว กรุณาตรวจสอบกะอีกครั้ง"));
    }

    @Transactional(readOnly=true)
    public List<Summary> recent(String username) {
        return shifts.findTop10ByCashierOrderByIdDesc(username).stream().map(this::summary).toList();
    }

    @Transactional(readOnly=true)
    public java.util.Optional<Summary> current(String username) {
        return shifts.findByCashierAndClosedAtIsNull(username).map(this::summary);
    }

    @Transactional
    public Summary open(String username, BigDecimal amount) {
        lock(username);
        if (shifts.findByCashierAndClosedAtIsNull(username).isPresent())
            throw new BusinessException("มีกะเปิดอยู่แล้ว");
        var shift = new CashierShift();
        shift.setCashier(username);
        shift.setOpenedAt(LocalDateTime.now());
        shift.setOpening(amount);
        return summary(shifts.save(shift));
    }

    @Transactional
    public Summary close(String username, Long id, BigDecimal amount) {
        var shift = requireOpen(username,id);
        shift.setClosedAt(LocalDateTime.now());
        shift.setCounted(amount);
        return summary(shift);
    }
}
