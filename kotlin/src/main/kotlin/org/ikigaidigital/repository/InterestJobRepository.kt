package org.ikigaidigital.repository

import java.util.UUID
import org.ikigaidigital.domain.InterestJob
import org.ikigaidigital.domain.JobReceipt
import org.ikigaidigital.domain.JobRequest

interface InterestJobRepository {
    fun insertOrGet(request: JobRequest): JobReceipt

    fun activateOrGetActive(): InterestJob?

    fun requestRecovery(jobId: UUID): Boolean

    fun tryFinalize(jobId: UUID)
}
