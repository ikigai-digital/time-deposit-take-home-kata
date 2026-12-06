package org.ikigaidigital.domain

import java.math.BigDecimal
import java.time.LocalDate

data class Withdrawal(
    val id: Int,
    val timeDepositId: Int,
    val amount: BigDecimal,
    val date: LocalDate,
)

data class DepositSnapshot(
    val id: Int,
    val planType: String,
    val bookedBalance: BigDecimal,
    val openedDate: LocalDate,
    val lastInterestAppliedDate: LocalDate?,
    val lastInterestEvaluatedPeriod: LocalDate?,
    val version: Long,
    val withdrawals: List<Withdrawal>,
)
