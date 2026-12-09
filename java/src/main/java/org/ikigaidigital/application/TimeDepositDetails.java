package org.ikigaidigital.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Read model of a deposit. {@code lastInterestAppliedDate} is null until interest is first applied. */
public record TimeDepositDetails(
    int id,
    String planType,
    BigDecimal balance,
    LocalDate openedDate,
    LocalDate lastInterestAppliedDate,
    List<WithdrawalDetails> withdrawals
) {
    public TimeDepositDetails {
        withdrawals = List.copyOf(withdrawals);
    }

    TimeDepositDetails withBalance(BigDecimal newBalance) {
        return new TimeDepositDetails(id, planType, newBalance, openedDate, lastInterestAppliedDate, withdrawals);
    }
}
