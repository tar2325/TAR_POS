package com.pos.backend.controller;

import com.pos.backend.service.HardwarePrinterService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/printer")
@RequiredArgsConstructor
@Tag(name = "Printer", description = "Direct USB ESC/POS printing for Xprinter XP-58 (0483:070B) and cash drawer")
public class PrinterController {

    private final HardwarePrinterService printerService;

    public record PrintJobRequest(
            @NotBlank String action,
            Integer width,
            Integer height,
            String pixels
    ) {
    }

    @GetMapping("/status")
    @Operation(summary = "Check Xprinter XP-58 (USB 0483:070B) connection status")
    public HardwarePrinterService.PrinterStatus status() {
        return printerService.status();
    }

    @PostMapping("/print")
    @Operation(summary = "Send ESC/POS receipt bitmap and/or cash drawer pulse directly to Xprinter XP-58")
    public HardwarePrinterService.PrintResult print(@Valid @RequestBody PrintJobRequest request) {
        return printerService.print(request.action(), request.width(), request.height(), request.pixels());
    }
}
