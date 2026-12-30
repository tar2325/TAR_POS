package com.pos.backend.controller;

import com.pos.backend.service.ShiftService;
import com.pos.backend.service.ShiftService.Summary;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.security.Principal;
import java.util.List;

@RestController
@org.springframework.context.annotation.Profile("!htdocs")
@RequestMapping("/shifts") @RequiredArgsConstructor
public class ShiftController {
    private final ShiftService shifts;
    public record Cash(@NotNull @DecimalMin("0") @Digits(integer=10,fraction=2) BigDecimal amount) {}

    @GetMapping
    public List<Summary> recent(Principal user) {
        return shifts.recent(user.getName());
    }

    @GetMapping("/current")
    public org.springframework.http.ResponseEntity<Summary> current(Principal user) {
        return shifts.current(user.getName())
                .map(org.springframework.http.ResponseEntity::ok)
                .orElseGet(() -> org.springframework.http.ResponseEntity.noContent().build());
    }

    @PostMapping
    public Summary open(Principal user, @Valid @RequestBody Cash cash) {
        return shifts.open(user.getName(),cash.amount());
    }

    @PostMapping("/{id}/close")
    public Summary close(Principal user, @PathVariable Long id, @Valid @RequestBody Cash cash) {
        return shifts.close(user.getName(),id,cash.amount());
    }
}
