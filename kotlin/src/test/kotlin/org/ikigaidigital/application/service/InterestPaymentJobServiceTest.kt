package org.ikigaidigital.application.service

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.ikigaidigital.domain.InterestJob
import org.ikigaidigital.domain.InterestPeriodPolicy
import org.ikigaidigital.domain.JobReceipt
import org.ikigaidigital.domain.JobRequest
import org.ikigaidigital.domain.JobStatus
import org.ikigaidigital.repository.InterestJobRepository
import org.ikigaidigital.service.InterestPaymentJobService
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

@Suppress("INVALID_CHARACTERS")
class InterestPaymentJobServiceTest {
    private val clock = Clock.fixed(Instant.parse("2026-03-03T00:15:00Z"), ZoneOffset.UTC)
    private val repository = RecordingJobRepository()
    private val jobs = InterestPaymentJobService(repository, InterestPeriodPolicy(), clock)

    @Test
    @JvmName("bus01")
    @DisplayName("[BUS-01]uses business today and submits a fixed closed cutoff when the date is omitted")
    fun `[BUS-01]uses business today and submits a fixed closed cutoff when the date is omitted`() {
        val receipt = jobs.submit(null)
        val expected = JobRequest(LocalDate.of(2026, 3, 3), LocalDate.of(2026, 2, 28))

        assertThat(repository.requests).containsExactly(expected)
        assertThat(receipt.requestedReferenceDate).isEqualTo(expected.requestedReferenceDate)
        assertThat(receipt.effectiveCutoffDate).isEqualTo(expected.effectiveCutoffDate)
        assertThat(receipt.status).isEqualTo(JobStatus.PENDING)
    }

    @Test
    @JvmName("bus03")
    @DisplayName("[BUS-03]rejects a future date without contacting the job repository")
    fun `[BUS-03]rejects a future date without contacting the job repository`() {
        assertFutureDateRejected(LocalDate.of(2026, 3, 4))
        assertThat(repository.requests).isEmpty()
    }

    private fun assertFutureDateRejected(date: LocalDate) {
        assertThrows<IllegalArgumentException> { jobs.submit(date) }
    }

    private class RecordingJobRepository : InterestJobRepository {
        val requests = mutableListOf<JobRequest>()

        override fun insertOrGet(request: JobRequest): JobReceipt {
            requests.add(request)
            return JobReceipt(UUID.randomUUID(), request.requestedReferenceDate, request.effectiveCutoffDate, JobStatus.PENDING)
        }

        override fun activateOrGetActive(): InterestJob = error("Activation is outside this test")

        override fun requestRecovery(jobId: UUID): Boolean = error("Recovery is outside this test")


        override fun tryFinalize(jobId: UUID): Unit = error("Finalization is outside this test")
    }
}
