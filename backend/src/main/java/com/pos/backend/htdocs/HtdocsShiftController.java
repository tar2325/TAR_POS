package com.pos.backend.htdocs;

import com.pos.backend.controller.ShiftController;
import com.pos.backend.service.ShiftService.Summary;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;

@RestController
@Profile("htdocs")
@RequestMapping("/shifts")
@RequiredArgsConstructor
@Tag(name = "Shifts (htdocs MariaDB pos_session)")
public class HtdocsShiftController {

    private final HtdocsShiftService shifts;

    @GetMapping
    public List<Summary> recent(Principal user) {
        return shifts.recent(user.getName());
    }

    @GetMapping("/current")
    public ResponseEntity<Summary> current(Principal user) {
        return shifts.current(user.getName())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping
    public Summary open(Principal user, @Valid @RequestBody ShiftController.Cash cash) {
        return shifts.open(user.getName(), cash.amount());
    }

    @PostMapping("/{id}/close")
    public Summary close(Principal user, @PathVariable Long id, @Valid @RequestBody ShiftController.Cash cash) {
        return shifts.close(user.getName(), id, cash.amount());
    }
}
