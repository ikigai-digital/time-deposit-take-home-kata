package org.ikigaidigital.application.port.out;

import org.ikigaidigital.application.TimeDepositDetails;

import java.util.List;

public interface LoadTimeDepositsPort {

    /** Returns all deposits with their withdrawals and balances exactly as stored. */
    List<TimeDepositDetails> loadAll();
}
