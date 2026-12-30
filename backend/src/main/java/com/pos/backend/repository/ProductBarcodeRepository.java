package com.pos.backend.repository;

import com.pos.backend.model.ProductBarcode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface ProductBarcodeRepository extends JpaRepository<ProductBarcode, Long> {
    boolean existsByBarcode(String barcode);

    boolean existsByBarcodeAndProductIdNot(String barcode, Long productId);

    @Query("select b from ProductBarcode b where b.product.id in :productIds")
    List<ProductBarcode> findByProductIdIn(@Param("productIds") Collection<Long> productIds);
}
