package org.ikigaidigital.interest

import org.ikigaidigital.TimeDeposit
import java.math.BigDecimal
import java.time.LocalDate

data class Withdrawal(
    val id: Int,
    val timeDepositId: Int,
    val amount: BigDecimal,
    val date: LocalDate,
)

data class WithdrawalView(val id: Int, val amount: BigDecimal, val date: LocalDate)

data class TimeDepositView(
    val id: Int,
    val planType: String,
    val balance: BigDecimal,
    val openedDate: LocalDate,
    val lastInterestAppliedDate: LocalDate?,
    val withdrawals: List<WithdrawalView>,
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

data class PreparedDeposit(
    val claim: DepositClaim,
    val snapshot: DepositSnapshot,
    val calculatorInput: TimeDeposit,
    val historicalBalance: BigDecimal,
)

data class CalculatedInterest(val preparedDeposit: PreparedDeposit, val delta: BigDecimal)

data class SettlementCommand(
    val claim: ClaimIdentity,
    val expectedVersion: Long,
    val expectedPreviousPeriod: LocalDate?,
    val referenceDate: LocalDate,
    val interestDelta: BigDecimal,
)

enum class SettlementOutcome {
    SETTLED, STALE_VERSION, STALE_CLAIM, ALREADY_RESOLVED, TECHNICAL_FAILURE,
}

data class ProcessingResult(
    val claim: ClaimIdentity,
    val outcome: SettlementOutcome,
    val reason: String? = null,
)
