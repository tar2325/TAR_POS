package com.pos.backend.repository;

import com.pos.backend.model.SaleOrder;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface SaleOrderRepository extends JpaRepository<SaleOrder, Long> {

    Optional<SaleOrder> findByReceiptNo(String receiptNo);

    interface ShiftTotals {
        Long getShiftId();
        long getBills();
        java.math.BigDecimal getCash();
        java.math.BigDecimal getTransfer();
    }

    @Query("""
        select o.shiftId as shiftId, count(o) as bills,
          coalesce(sum(case when o.paymentMethod='CASH' then o.total else 0 end),0) as cash,
          coalesce(sum(case when o.paymentMethod='TRANSFER' then o.total else 0 end),0) as transfer
        from SaleOrder o where o.shiftId in :ids and o.refunded = false
        group by o.shiftId
        """)
    List<ShiftTotals> totals(@Param("ids") List<Long> ids);

    @EntityGraph(attributePaths = {"items"})
    @Query("SELECT DISTINCT o FROM SaleOrder o WHERE o.shiftId = :shiftId ORDER BY o.createdAt DESC")
    List<SaleOrder> findByShiftIdWithItems(@Param("shiftId") Long shiftId);

    @EntityGraph(attributePaths = {"items"})
    @Query("SELECT o FROM SaleOrder o WHERE o.receiptNo = :receiptNo")
    Optional<SaleOrder> findByReceiptNoWithItems(@Param("receiptNo") String receiptNo);

    @EntityGraph(attributePaths = {"items"})
    @Query("SELECT DISTINCT o FROM SaleOrder o WHERE o.createdAt >= :start AND o.createdAt <= :end ORDER BY o.createdAt DESC")
    List<SaleOrder> findByCreatedAtBetweenWithItems(
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end
    );

    /** Paging and fetching items together would read every bill ever sold, so page the ids first. */
    @Query("SELECT o.id FROM SaleOrder o ORDER BY o.createdAt DESC, o.id DESC")
    List<Long> findRecentIds(Pageable pageable);

    @EntityGraph(attributePaths = {"items"})
    @Query("SELECT DISTINCT o FROM SaleOrder o WHERE o.id IN :ids ORDER BY o.createdAt DESC, o.id DESC")
    List<SaleOrder> findByIdsWithItems(@Param("ids") List<Long> ids);
}
