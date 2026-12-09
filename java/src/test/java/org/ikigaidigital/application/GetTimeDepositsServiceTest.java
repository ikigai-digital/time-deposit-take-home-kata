package org.ikigaidigital.application;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GetTimeDepositsServiceTest {
    private static final LocalDate OPENED = LocalDate.of(2024, 1, 1);
    private static final LocalDate INTEREST_APPLIED = LocalDate.of(2024, 3, 1);

    @Test
    void returnsEveryFieldAndRoundsTheStoredBalanceToCents() {
        var withdrawal = new WithdrawalDetails(7, new BigDecimal("25.50"), LocalDate.of(2024, 2, 10));
        var service = new GetTimeDepositsService(() -> List.of(
            new TimeDepositDetails(1, "basic", new BigDecimal("18.020000000000017"), OPENED, INTEREST_APPLIED,
                List.of(withdrawal)),
            new TimeDepositDetails(2, "student", new BigDecimal("1200"), OPENED, null, List.of())
        ));

        assertThat(service.getTimeDeposits()).containsExactly(
            new TimeDepositDetails(1, "basic", new BigDecimal("18.02"), OPENED, INTEREST_APPLIED,
                List.of(withdrawal)),
            new TimeDepositDetails(2, "student", new BigDecimal("1200.00"), OPENED, null, List.of())
        );
    }

    @Test
    void roundsHalfACentUp() {
        var service = new GetTimeDepositsService(() -> List.of(
            new TimeDepositDetails(1, "basic", new BigDecimal("10.005"), OPENED, null, List.of())
        ));

        assertThat(service.getTimeDeposits().getFirst().balance()).isEqualTo(new BigDecimal("10.01"));
    }
}
