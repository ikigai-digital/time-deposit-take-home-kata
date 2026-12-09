package org.ikigaidigital.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import org.ikigaidigital.domain.TimeDeposit;
import org.ikigaidigital.application.TimeDepositDetails;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "\"timeDeposits\"")
class TimeDepositEntity {
    @Id
    private int id;

    @Column(name = "\"planType\"", nullable = false)
    private String planType;

    @Column(name = "\"openedDate\"", nullable = false)
    private LocalDate openedDate;

    @Column(name = "\"lastInterestAppliedDate\"")
    private LocalDate lastInterestAppliedDate;

    @Column(nullable = false)
    private BigDecimal balance;

    @OneToMany(mappedBy = "timeDeposit")
    @OrderBy("id")
    private List<WithdrawalEntity> withdrawals = new ArrayList<>();

    protected TimeDepositEntity() {
    }

    int id() {
        return id;
    }

    TimeDeposit toDomain() {
        return new TimeDeposit(id, planType, balance.doubleValue(), openedDate, lastInterestAppliedDate);
    }

    TimeDepositDetails toDetails() {
        return new TimeDepositDetails(id, planType, balance, openedDate, lastInterestAppliedDate,
                withdrawals.stream().map(WithdrawalEntity::toDetails).toList());
    }

    void applyBalance(TimeDeposit deposit) {
        balance = BigDecimal.valueOf(deposit.balance());
        lastInterestAppliedDate = deposit.lastInterestAppliedDate();
    }
}
