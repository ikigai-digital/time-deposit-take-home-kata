package org.ikigaidigital.interest

import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

@Service
class InterestPaymentJobService(
    private val jobs: InterestJobRepository,
    private val periodPolicy: InterestPeriodPolicy,
    private val businessClock: Clock,
) {
    fun submit(requestedDate: LocalDate?): JobReceipt =
        throw UnsupportedOperationException("Job submission is not implemented")

    fun activateOrGetActive(): InterestJob? =
        throw UnsupportedOperationException("Job activation is not implemented")

    fun requestRecovery(jobId: UUID): Boolean =
        throw UnsupportedOperationException("Operator recovery is not implemented")

    fun tryFinalize(jobId: UUID): Unit =
        throw UnsupportedOperationException("Job finalization is not implemented")
}
