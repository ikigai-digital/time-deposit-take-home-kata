package org.ikigaidigital.interest

import java.util.UUID

interface InterestJobRepository {
    fun insertOrGet(request: JobRequest): JobReceipt

    fun activateOrGetActive(): InterestJob?

    fun tryFinalize(jobId: UUID)
}
