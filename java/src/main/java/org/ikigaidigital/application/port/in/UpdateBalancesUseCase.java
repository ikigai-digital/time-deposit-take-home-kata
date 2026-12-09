package org.ikigaidigital.application.port.in;

import java.time.LocalDate;
import java.util.Optional;

public interface UpdateBalancesUseCase {

    /** Applies one month of interest to all eligible deposits. Without a date, uses today in UTC. */
    void updateBalances(Optional<LocalDate> asOfDate);
}
