package org.ikigaidigital.interest

import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate

@Service
class TimeDepositService(
    private val deposits: TimeDepositRepository,
    private val claims: DepositClaimRepository,
    private val periodPolicy: InterestPeriodPolicy,
    private val history: HistoricalBalanceResolver,
    private val calculator: CalculatorAdapter,
    private val transactions: TransactionTemplate,
) {
    fun findAll(): List<TimeDepositView> =
        throw UnsupportedOperationException("Deposit retrieval is not implemented")

    fun processInterestBatch(claims: List<DepositClaim>, cutoff: LocalDate): List<ProcessingResult> =
        throw UnsupportedOperationException("Interest batch processing is not implemented")
}
