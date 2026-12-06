package org.ikigaidigital.interest

import org.ikigaidigital.TimeDepositCalculator
import org.springframework.stereotype.Component
import java.time.LocalDate

@Component
class CalculatorAdapter {
    private val calculator = TimeDepositCalculator()

    fun calculate(batch: List<PreparedDeposit>, referenceDate: LocalDate): List<CalculatedInterest> =
        throw UnsupportedOperationException("Legacy calculator adapter is not implemented")
}
