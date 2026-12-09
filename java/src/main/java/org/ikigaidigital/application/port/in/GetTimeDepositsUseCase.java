package org.ikigaidigital.application.port.in;

import org.ikigaidigital.application.TimeDepositDetails;

import java.util.List;

public interface GetTimeDepositsUseCase {

    /** Returns all deposits with balances rounded to two decimal places. */
    List<TimeDepositDetails> getTimeDeposits();
}
