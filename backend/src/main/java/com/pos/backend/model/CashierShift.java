package com.pos.backend.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity @Table(name="cashier_shifts")
@Getter @Setter
public class CashierShift {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY)
    private Long id;
    private String cashier;
    private LocalDateTime openedAt;
    private LocalDateTime closedAt;
    private BigDecimal opening;
    private BigDecimal counted;
}
