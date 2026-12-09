package org.ikigaidigital.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.ikigaidigital.application.WithdrawalDetails;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "withdrawals")
class WithdrawalEntity {
    @Id
    private int id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "\"timeDepositId\"", nullable = false)
    private TimeDepositEntity timeDeposit;

    @Column(nullable = false)
    private BigDecimal amount;

    @Column(name = "\"date\"", nullable = false)
    private LocalDate date;

    protected WithdrawalEntity() {
    }

    WithdrawalDetails toDetails() {
        return new WithdrawalDetails(id, amount, date);
    }
}
