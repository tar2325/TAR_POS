package com.pos.backend.repository;

import com.pos.backend.model.CashierShift;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface ShiftRepository extends JpaRepository<CashierShift, Long> {
    Optional<CashierShift> findByCashierAndClosedAtIsNull(String cashier);
    List<CashierShift> findTop10ByCashierOrderByIdDesc(String cashier);
}
