package org.ikigaidigital.adapter.persistence

import org.ikigaidigital.interest.ClaimIdentity
import org.ikigaidigital.interest.DepositClaim
import org.ikigaidigital.interest.DepositClaimRepository
import org.ikigaidigital.interest.RetryDetails
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class PostgresDepositClaimRepository : DepositClaimRepository {
    override fun claimBatch(jobId: UUID, limit: Int, workerId: String): List<DepositClaim> =
        throw UnsupportedOperationException("Batch claiming is not implemented")

    override fun renew(claim: ClaimIdentity): Boolean =
        throw UnsupportedOperationException("Claim renewal is not implemented")

    override fun lockAndValidate(claim: ClaimIdentity): Boolean =
        throw UnsupportedOperationException("Claim validation is not implemented")

    override fun release(claim: ClaimIdentity): Boolean =
        throw UnsupportedOperationException("Claim release is not implemented")

    override fun scheduleRetry(claim: ClaimIdentity, retry: RetryDetails): Unit =
        throw UnsupportedOperationException("Retry scheduling is not implemented")

    override fun markFailed(claim: ClaimIdentity, reason: String): Unit =
        throw UnsupportedOperationException("Claim failure recording is not implemented")
}
