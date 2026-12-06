package org.ikigaidigital.adapter.persistence

import org.ikigaidigital.interest.InterestJob
import org.ikigaidigital.interest.InterestJobRepository
import org.ikigaidigital.interest.JobReceipt
import org.ikigaidigital.interest.JobRequest
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class PostgresInterestJobRepository : InterestJobRepository {
    override fun insertOrGet(request: JobRequest): JobReceipt =
        throw UnsupportedOperationException("Durable job submission is not implemented")

    override fun activateOrGetActive(): InterestJob? =
        throw UnsupportedOperationException("Job activation is not implemented")

    override fun tryFinalize(jobId: UUID): Unit =
        throw UnsupportedOperationException("Job finalization is not implemented")
}
