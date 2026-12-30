package com.pos.backend.htdocs;

import com.pos.backend.dto.SaleDtos;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@Profile("htdocs")
@RequestMapping("/sales")
@RequiredArgsConstructor
@Tag(name = "Sales (htdocs MariaDB orders)")
public class HtdocsSaleController {

    private final HtdocsSaleService saleService;

    @PostMapping
    public ResponseEntity<SaleDtos.SaleOrderResponse> checkout(
            @Valid @RequestBody SaleDtos.CreateSaleRequest request,
            Authentication auth
    ) {
        String username = auth != null ? auth.getName() : "admin";
        return ResponseEntity.status(HttpStatus.CREATED).body(saleService.checkout(request, username));
    }

    @GetMapping
    public List<SaleDtos.SaleOrderResponse> list(@RequestParam(defaultValue = "100") int limit) {
        return saleService.list(limit);
    }

    @GetMapping("/{receiptNo}")
    public SaleDtos.SaleOrderResponse getByReceiptNo(@PathVariable String receiptNo) {
        return saleService.getByReceiptNo(receiptNo);
    }

    @GetMapping("/shift/{shiftId}")
    public List<SaleDtos.SaleOrderResponse> listByShift(@PathVariable Long shiftId) {
        return saleService.listByShift(shiftId);
    }

    @PostMapping("/{receiptNo}/refund")
    public SaleDtos.SaleOrderResponse refund(
            @PathVariable String receiptNo,
            @Valid @RequestBody SaleDtos.RefundSaleRequest request,
            Authentication auth
    ) {
        String username = auth != null ? auth.getName() : "admin";
        return saleService.refund(receiptNo, request.shiftId(), username);
    }

    @GetMapping("/summary")
    public SaleDtos.DailySalesSummaryResponse summary(
            @RequestParam(defaultValue = "today") String period,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate
    ) {
        return saleService.getSummary(period, startDate, endDate);
    }
}
