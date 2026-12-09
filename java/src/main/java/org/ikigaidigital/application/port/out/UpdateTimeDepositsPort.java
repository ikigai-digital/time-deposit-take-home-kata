package org.ikigaidigital.application.port.out;

import org.ikigaidigital.TimeDeposit;

import java.util.List;
import java.util.function.Consumer;

public interface UpdateTimeDepositsPort {

    /**
     * Loads all deposits, passes them to {@code update} and stores the changed balances and interest dates.
     *
     * <p>Implementations do this in one transaction and lock the deposits before reading them, so that
     * concurrent calls run one after another. If {@code update} throws, nothing is stored.
     */
    void updateAll(Consumer<List<TimeDeposit>> update);
}
