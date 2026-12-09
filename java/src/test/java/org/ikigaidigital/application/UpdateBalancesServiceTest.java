package org.ikigaidigital.application;

import org.ikigaidigital.domain.TimeDeposit;
import org.ikigaidigital.domain.TimeDepositCalculator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class UpdateBalancesServiceTest {
    // Already 2 March in Tokyo, still 1 March in UTC.
    private static final Clock CLOCK =
        Clock.fixed(Instant.parse("2024-03-01T20:00:00Z"), ZoneId.of("Asia/Tokyo"));

    private static final LocalDate OPENED = LocalDate.of(2024, 1, 1);

    private final List<TimeDeposit> stored = new ArrayList<>(List.of(
        new TimeDeposit(1, "basic", 1200.00, OPENED),
        new TimeDeposit(2, "premium", 1200.00, OPENED)));
    private final UpdateBalancesService service = new UpdateBalancesService(update -> {
        var updated = update.apply(List.copyOf(stored));
        stored.clear();
        stored.addAll(updated);
    }, new TimeDepositCalculator(), CLOCK);

    @Test
    void updatesAllDepositsAsOfTheGivenDate() {
        var day45 = LocalDate.of(2024, 2, 15);

        service.updateBalances(Optional.of(day45));

        assertThat(stored).containsExactly(
            new TimeDeposit(1, "basic", 1201.00, OPENED, day45),
            new TimeDeposit(2, "premium", 1200.00, OPENED, null));
    }

    @Test
    void usesTodayInUtcWhenNoDateIsGiven() {
        service.updateBalances(Optional.empty());

        var today = LocalDate.of(2024, 3, 1);
        assertThat(stored).containsExactly(
            new TimeDeposit(1, "basic", 1201.00, OPENED, today),
            new TimeDeposit(2, "premium", 1205.00, OPENED, today));
    }
}
