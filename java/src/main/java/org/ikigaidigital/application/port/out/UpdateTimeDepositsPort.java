package org.ikigaidigital.application.port.out;

import org.ikigaidigital.domain.TimeDeposit;

import java.util.List;
import java.util.function.UnaryOperator;

public interface UpdateTimeDepositsPort {

    /**
     * Loads all deposits, passes them to {@code update} and stores the balances and interest dates of the
     * deposits it returns.
     *
     * <p>Implementations do this in one transaction and lock the deposits before reading them, so that
     * concurrent calls run one after another. If {@code update} throws, nothing is stored.
     */
    void updateAll(UnaryOperator<List<TimeDeposit>> update);
}
