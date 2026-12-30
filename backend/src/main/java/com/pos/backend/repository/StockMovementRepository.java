package com.pos.backend.repository;

import com.pos.backend.dto.StockDtos;
import com.pos.backend.model.StockMovement;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface StockMovementRepository extends JpaRepository<StockMovement, Long> {

    /** Reads only the product name: the whole product would bring its picture along. */
    @Query("""
            select new com.pos.backend.dto.StockDtos$MovementResponse(
              m.id, p.id, p.name, m.type, m.quantity, m.stockBefore, m.stockAfter, m.note, m.createdBy, m.createdAt)
            from StockMovement m join m.product p
            where :productId is null or p.id = :productId
            order by m.createdAt desc, m.id desc
            """)
    List<StockDtos.MovementResponse> findRecent(@Param("productId") Long productId, Pageable pageable);

    boolean existsByProductId(Long productId);
}
