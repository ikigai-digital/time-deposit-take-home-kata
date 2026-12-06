package org.ikigaidigital.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import org.ikigaidigital.TimeDepositCalculator
import org.springframework.stereotype.Component

@Component
class CalculatorAdapter {
    private val calculator = TimeDepositCalculator()

    fun calculate(batch: List<PreparedDeposit>, referenceDate: LocalDate): List<CalculatedInterest> {
        val inputs = batch.map { it.calculatorInput.copy() }
        calculator.updateBalance(inputs, referenceDate)

        return batch.zip(inputs) { prepared, output ->
            val delta = BigDecimal.valueOf(output.balance)
                .subtract(BigDecimal.valueOf(prepared.calculatorInput.balance))
                .setScale(2, RoundingMode.HALF_UP)
            CalculatedInterest(prepared, delta)
        }
    }
}
