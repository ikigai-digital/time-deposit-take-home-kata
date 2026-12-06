package org.ikigaidigital.interest

import org.springframework.stereotype.Component
import java.time.LocalDate

@Component
class InterestPeriodPolicy {
    fun closedCutoff(requested: LocalDate, today: LocalDate): LocalDate? =
        throw UnsupportedOperationException("Closed-period cutoff is not implemented")

    fun nextPeriod(deposit: DepositSnapshot, cutoff: LocalDate): LocalDate? =
        throw UnsupportedOperationException("Next interest period is not implemented")
}
