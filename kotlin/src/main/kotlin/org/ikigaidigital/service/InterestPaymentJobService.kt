package org.ikigaidigital.service

import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import org.ikigaidigital.repository.InterestJobRepository
import org.ikigaidigital.domain.InterestPeriodPolicy
import org.ikigaidigital.domain.InterestJob
import org.ikigaidigital.domain.JobReceipt
import org.ikigaidigital.domain.JobRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class InterestPaymentJobService(
    private val jobs: InterestJobRepository,
    private val periodPolicy: InterestPeriodPolicy,
    private val businessClock: Clock,
) {
    @Transactional
    fun submit(requestedDate: LocalDate?): JobReceipt {
        val today = LocalDate.now(businessClock)
        val requested = requestedDate ?: today

        return jobs.insertOrGet(JobRequest(requested, periodPolicy.closedCutoff(requested, today)))
    }

    @Transactional
    fun activateOrGetActive(): InterestJob? = jobs.activateOrGetActive()

    @Transactional
    fun requestRecovery(jobId: UUID): Boolean = jobs.requestRecovery(jobId)

    @Transactional
    fun tryFinalize(jobId: UUID) = jobs.tryFinalize(jobId)
}
