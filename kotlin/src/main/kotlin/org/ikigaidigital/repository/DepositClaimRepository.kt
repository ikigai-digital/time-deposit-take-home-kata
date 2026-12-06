package org.ikigaidigital.repository

import java.util.UUID
import org.ikigaidigital.domain.ClaimIdentity
import org.ikigaidigital.domain.DepositClaim
import org.ikigaidigital.domain.RetryDetails

interface DepositClaimRepository {
    fun claimBatch(jobId: UUID, limit: Int, workerId: String): List<DepositClaim>

    fun renew(claim: ClaimIdentity): Boolean

    /** Renews available locks and returns tokens that the database still considers live. */
    fun renewActive(tokens: Set<UUID>): Set<UUID>

    fun lockAndValidate(claim: ClaimIdentity): Boolean

    fun release(claim: ClaimIdentity): Boolean

    fun scheduleRetry(claim: ClaimIdentity, retry: RetryDetails): Boolean

    fun markFailed(claim: ClaimIdentity, reason: String): Boolean

    fun resetFailedClaims(jobId: UUID): Int
}
