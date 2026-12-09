package org.ikigaidigital.application;

import org.ikigaidigital.domain.TimeDepositCalculator;
import org.ikigaidigital.application.port.in.UpdateBalancesUseCase;
import org.ikigaidigital.application.port.out.UpdateTimeDepositsPort;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;

public class UpdateBalancesService implements UpdateBalancesUseCase {
    private final UpdateTimeDepositsPort updateTimeDeposits;
    private final TimeDepositCalculator calculator;
    private final Clock clock;

    public UpdateBalancesService(UpdateTimeDepositsPort updateTimeDeposits, TimeDepositCalculator calculator,
                                 Clock clock) {
        this.updateTimeDeposits = updateTimeDeposits;
        this.calculator = calculator;
        this.clock = clock;
    }

    @Override
    public void updateBalances(Optional<LocalDate> asOfDate) {
        LocalDate effectiveDate = asOfDate.orElseGet(this::todayInUtc);
        updateTimeDeposits.updateAll(deposits -> calculator.updateBalance(deposits, effectiveDate));
    }

    private LocalDate todayInUtc() {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
