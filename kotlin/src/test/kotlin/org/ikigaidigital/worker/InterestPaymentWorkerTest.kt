package org.ikigaidigital.worker

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.ikigaidigital.configuration.WorkerProperties
import org.ikigaidigital.domain.ClaimIdentity
import org.ikigaidigital.domain.ClaimStatus
import org.ikigaidigital.domain.DepositClaim
import org.ikigaidigital.domain.InterestJob
import org.ikigaidigital.domain.JobStatus
import org.ikigaidigital.observability.ProcessingPhaseMetrics
import org.ikigaidigital.repository.DepositClaimRepository
import org.ikigaidigital.service.InterestPaymentJobService
import org.ikigaidigital.service.TimeDepositService
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class InterestPaymentWorkerTest {
    private val jobs = mock(InterestPaymentJobService::class.java)
    private val claims = mock(DepositClaimRepository::class.java)
    private val deposits = mock(TimeDepositService::class.java)
    private val cutoff = LocalDate.of(2026, 2, 28)
    private val job = InterestJob(UUID.randomUUID(), cutoff, cutoff, JobStatus.PROCESSING, Instant.EPOCH, null, 2)

    @Test
    fun `processes consecutive batches before the polling interval elapses`() {
        val drained = CountDownLatch(1)
        val metrics = SimpleMeterRegistry()
        `when`(jobs.activateOrGetActive()).thenReturn(job)
        `when`(claims.claimBatch(eq(job.id) ?: job.id, eq(1), anyString()))
            .thenReturn(listOf(claim(1)), listOf(claim(2)))
            .thenAnswer {
                drained.countDown()
                emptyList<DepositClaim>()
            }

        val worker = worker(Duration.ofSeconds(10), metrics)
        try {
            worker.start()
            assertThat(drained.await(3, TimeUnit.SECONDS)).isTrue()
            assertThat(metrics.timer("interest.payment.batch").count()).isEqualTo(2L)
        } finally {
            worker.stop()
        }
    }

    @Test
    fun `waits for the polling interval after an empty acquisition`() {
        val interval = Duration.ofMillis(400)
        val firstAcquisition = CompletableFuture<Long>()
        val secondAcquisition = CompletableFuture<Long>()
        `when`(jobs.activateOrGetActive()).thenReturn(job)
        `when`(claims.claimBatch(eq(job.id) ?: job.id, eq(1), anyString())).thenAnswer {
            val now = System.nanoTime()
            if (!firstAcquisition.complete(now)) secondAcquisition.complete(now)
            emptyList<DepositClaim>()
        }

        val worker = worker(interval, SimpleMeterRegistry())
        try {
            worker.start()
            val first = firstAcquisition.get(3, TimeUnit.SECONDS)
            val next = secondAcquisition.get(3, TimeUnit.SECONDS)
            assertThat(next - first).isGreaterThanOrEqualTo(interval.toNanos())
        } finally {
            worker.stop()
        }
    }

    private fun worker(interval: Duration, metrics: SimpleMeterRegistry) = InterestPaymentWorker(
        jobs, claims, deposits, WorkerProperties(
            batchSize = 1,
            concurrency = 1,
            pollingInterval = interval,
            maxAttempts = 3,
            initialRetryDelay = Duration.ofSeconds(1),
            maxRetryDelay = Duration.ofSeconds(1),
            leaseDuration = Duration.ofSeconds(30),
        ), metrics, ProcessingPhaseMetrics(metrics),
    )

    private fun claim(depositId: Int) = DepositClaim(
        ClaimIdentity(depositId, job.id, cutoff, "worker", UUID.randomUUID()),
        Instant.EPOCH, 1, null, ClaimStatus.CLAIMED,
    )
}
