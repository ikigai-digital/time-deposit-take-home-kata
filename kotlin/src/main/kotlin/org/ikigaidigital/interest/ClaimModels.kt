package org.ikigaidigital.interest

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class ClaimIdentity(
    val depositId: Int,
    val jobId: UUID,
    val interestPeriod: LocalDate,
    val workerId: String,
    val token: UUID,
)

data class DepositClaim(
    val identity: ClaimIdentity,
    val leaseUntil: Instant,
    val attempts: Int,
    val nextAttemptAt: Instant?,
    val status: ClaimStatus,
)

enum class ClaimStatus {
    CLAIMED, RETRY_PENDING, FAILED,
}

data class RetryDetails(val attempts: Int, val nextAttemptAt: Instant, val reason: String)
