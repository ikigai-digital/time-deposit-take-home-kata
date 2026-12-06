package org.ikigaidigital.domain

import java.math.BigDecimal
import java.time.LocalDate
import org.ikigaidigital.TimeDeposit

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
    val retryable: Boolean = true,
    val failure: OperationFailure? = null,
)

enum class FailureClassification { TRANSIENT, PERMANENT, UNKNOWN }

class OperationFailure internal constructor(
    val classification: FailureClassification,
    val sqlState: String?,
    val exceptionType: String,
    val diagnosticStack: Throwable?,
) {
    val retryable: Boolean
        get() = classification != FailureClassification.PERMANENT
}
