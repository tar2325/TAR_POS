package com.pos.backend.dto;

import com.pos.backend.model.Product;

import java.math.BigDecimal;
import java.util.List;

public record ProductResponse(
        Long id,
        String sku,
        String barcode,
        String name,
        BigDecimal price,
        BigDecimal costPrice,
        Long categoryId,
        String imageUrl,
        Integer stock,
        Integer minStock,
        Boolean active,
        List<BarcodeDto> extraBarcodes) {

    public ProductResponse withExtraBarcodes(List<BarcodeDto> barcodes) {
        return new ProductResponse(id, sku, barcode, name, price, costPrice, categoryId, imageUrl, stock, minStock,
                active, barcodes);
    }

    public static ProductResponse from(Product p) {
        return from(p, p.getExtraBarcodes().stream().map(b -> new BarcodeDto(b.getBarcode(), b.getPackQty())).toList());
    }

    public static ProductResponse from(Product p, List<BarcodeDto> extraBarcodes) {
        return new ProductResponse(
                p.getId(), p.getSku(), p.getBarcode(), p.getName(), p.getPrice(), p.getCostPrice(),
                p.getCategory().getId(), ProductImage.url(p.getId(), p.getImageUrl()), p.getStock(), p.getMinStock(), p.getActive(),
                extraBarcodes);
    }
}
