package org.ikigaidigital.domain

import java.math.BigDecimal
import java.time.LocalDate

class HistoricalBalanceResolver {
    fun resolve(deposit: DepositSnapshot, referenceDate: LocalDate): BigDecimal =
        deposit.bookedBalance + deposit.withdrawals.asSequence()
            .filter { it.date > referenceDate }
            .sumOf { it.amount }
}
