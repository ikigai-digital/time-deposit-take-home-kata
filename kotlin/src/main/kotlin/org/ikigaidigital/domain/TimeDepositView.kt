package org.ikigaidigital.domain

import java.math.BigDecimal
import java.time.LocalDate

data class WithdrawalView(val id: Int, val amount: BigDecimal, val date: LocalDate)

data class TimeDepositView(
    val id: Int,
    val planType: String,
    val balance: BigDecimal,
    val openedDate: LocalDate,
    val lastInterestAppliedDate: LocalDate?,
    val withdrawals: List<WithdrawalView>,
)
