package com.pos.backend.htdocs;

import com.pos.backend.dto.BarcodeLookupDtos;
import com.pos.backend.dto.ProductResponse;
import com.pos.backend.exception.NotFoundException;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@Profile("htdocs")
@RequestMapping("/lookup")
@RequiredArgsConstructor
@Tag(name = "Barcode Lookup (htdocs MariaDB)")
public class HtdocsLookupController {

    private final HtdocsProductService productService;

    @GetMapping("/barcode/{code}")
    public ResponseEntity<BarcodeLookupDtos.LookupResponse> lookup(
            @PathVariable String code,
            @RequestParam(defaultValue = "false") boolean refresh) {
        String normalized = code != null ? code.trim() : "";
        String origin = normalized.startsWith("885") ? "ประเทศไทย (885)" : "สากล";

        try {
            ProductResponse existing = productService.scan(normalized);
            BarcodeLookupDtos.SuggestionDto suggestion = new BarcodeLookupDtos.SuggestionDto(
                    normalized,
                    existing.name(),
                    null,
                    null,
                    existing.imageUrl(),
                    null,
                    "LOCAL",
                    100,
                    false
            );
            return ResponseEntity.ok(new BarcodeLookupDtos.LookupResponse(
                    "LOCAL",
                    normalized,
                    true,
                    origin,
                    "พบสินค้าในฐานข้อมูล htdocs แล้ว",
                    existing.id(),
                    suggestion,
                    List.of()
            ));
        } catch (NotFoundException e) {
            return ResponseEntity.ok(new BarcodeLookupDtos.LookupResponse(
                    "NOT_FOUND",
                    normalized,
                    true,
                    origin,
                    "ไม่พบสินค้าในฐานข้อมูล htdocs กรุณากรอกข้อมูลสินค้าใหม่",
                    null,
                    null,
                    List.of()
            ));
        }
    }
}
