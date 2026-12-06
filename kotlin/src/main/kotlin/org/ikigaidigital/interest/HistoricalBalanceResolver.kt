package org.ikigaidigital.interest

import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.LocalDate

@Component
class HistoricalBalanceResolver {
    fun resolve(deposit: DepositSnapshot, referenceDate: LocalDate): BigDecimal =
        throw UnsupportedOperationException("Historical balance resolution is not implemented")
}
