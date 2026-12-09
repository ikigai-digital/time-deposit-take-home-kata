package org.ikigaidigital.application;

import org.ikigaidigital.application.port.in.GetTimeDepositsUseCase;
import org.ikigaidigital.application.port.out.LoadTimeDepositsPort;

import java.math.RoundingMode;
import java.util.List;

public class GetTimeDepositsService implements GetTimeDepositsUseCase {
    private final LoadTimeDepositsPort loadTimeDeposits;

    public GetTimeDepositsService(LoadTimeDepositsPort loadTimeDeposits) {
        this.loadTimeDeposits = loadTimeDeposits;
    }

    @Override
    public List<TimeDepositDetails> getTimeDeposits() {
        return loadTimeDeposits.loadAll().stream()
            .map(deposit -> deposit.withBalance(deposit.balance().setScale(2, RoundingMode.HALF_UP)))
            .toList();
    }
}
