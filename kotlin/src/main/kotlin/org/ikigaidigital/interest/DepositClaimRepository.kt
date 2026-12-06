package org.ikigaidigital.interest

import java.util.UUID

interface DepositClaimRepository {
    fun claimBatch(jobId: UUID, limit: Int, workerId: String): List<DepositClaim>

    fun renew(claim: ClaimIdentity): Boolean

    fun lockAndValidate(claim: ClaimIdentity): Boolean

    fun release(claim: ClaimIdentity): Boolean

    fun scheduleRetry(claim: ClaimIdentity, retry: RetryDetails)

    fun markFailed(claim: ClaimIdentity, reason: String)
}
