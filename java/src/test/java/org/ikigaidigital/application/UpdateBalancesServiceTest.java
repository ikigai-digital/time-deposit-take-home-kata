package org.ikigaidigital.application;

import org.ikigaidigital.TimeDeposit;
import org.ikigaidigital.TimeDepositCalculator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class UpdateBalancesServiceTest {
    // Already 2 March in Tokyo, still 1 March in UTC.
    private static final Clock CLOCK =
        Clock.fixed(Instant.parse("2024-03-01T20:00:00Z"), ZoneId.of("Asia/Tokyo"));

    private final TimeDeposit basic = new TimeDeposit(1, "basic", 1200.00, LocalDate.of(2024, 1, 1));
    private final TimeDeposit premium = new TimeDeposit(2, "premium", 1200.00, LocalDate.of(2024, 1, 1));
    private final UpdateBalancesService service = new UpdateBalancesService(
        update -> update.accept(List.of(basic, premium)), new TimeDepositCalculator(), CLOCK);

    @Test
    void updatesAllDepositsAsOfTheGivenDate() {
        var day45 = LocalDate.of(2024, 2, 15);

        service.updateBalances(Optional.of(day45));

        assertThat(basic.getBalance()).isEqualTo(1201.00);
        assertThat(basic.getLastInterestAppliedDate()).isEqualTo(day45);
        assertThat(premium.getBalance()).isEqualTo(1200.00);
        assertThat(premium.getLastInterestAppliedDate()).isNull();
    }

    @Test
    void usesTodayInUtcWhenNoDateIsGiven() {
        service.updateBalances(Optional.empty());

        assertThat(basic.getBalance()).isEqualTo(1201.00);
        assertThat(basic.getLastInterestAppliedDate()).isEqualTo(LocalDate.of(2024, 3, 1));
        assertThat(premium.getBalance()).isEqualTo(1205.00);
        assertThat(premium.getLastInterestAppliedDate()).isEqualTo(LocalDate.of(2024, 3, 1));
    }
}
