package org.ikigaidigital.worker

import io.micrometer.core.instrument.DistributionSummary
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import jakarta.annotation.PreDestroy
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.ikigaidigital.domain.FailureClassification
import org.ikigaidigital.observability.ProcessingPhaseMetrics
import org.ikigaidigital.observability.classifyOperationFailure
import org.ikigaidigital.observability.measure
import org.ikigaidigital.repository.DepositClaimRepository
import org.ikigaidigital.service.InterestPaymentJobService
import org.ikigaidigital.service.TimeDepositService
import org.ikigaidigital.domain.ProcessingResult
import org.ikigaidigital.domain.SettlementOutcome
import org.ikigaidigital.configuration.WorkerProperties
import org.ikigaidigital.domain.DepositClaim
import org.ikigaidigital.domain.RetryDetails
import org.ikigaidigital.domain.InterestJob
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

private const val LOG_ICON = "⚙️"

@Component
class InterestPaymentWorker(
    private val jobs: InterestPaymentJobService,
    private val claims: DepositClaimRepository,
    private val deposits: TimeDepositService,
    private val settings: WorkerProperties,
    private val metrics: MeterRegistry,
    private val phases: ProcessingPhaseMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val instanceId = UUID.randomUUID()
    private val sequence = AtomicInteger()
    private val capacity = Semaphore(settings.concurrency)
    private val pool = ScheduledThreadPoolExecutor(settings.concurrency) { task: Runnable ->
        Thread(task, "interest-payment-${sequence.incrementAndGet()}")
    }.apply {
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
    }
    private val renewals = ScheduledThreadPoolExecutor(settings.concurrency) { task: Runnable ->
        Thread(task, "interest-lease-${sequence.incrementAndGet()}")
    }.apply {
        removeOnCancelPolicy = true
    }

    private val batchFill = DistributionSummary.builder("interest.payment.batch.fill.ratio").register(metrics)
    private val emptyAcquisitions = metrics.counter("interest.payment.batch.acquisition.empty")
    private val batchDuration = metrics.timer("interest.payment.batch")
    private val pollDuration = metrics.timer("interest.payment.poll")

    init {
        Gauge.builder("interest.payment.worker.utilization", capacity) {
            (settings.concurrency - it.availablePermits()).toDouble() / settings.concurrency
        }.register(metrics)
        Gauge.builder("interest.payment.executor.queue.size", pool) { it.queue.size.toDouble() }
            .tag("executor", "worker").register(metrics)
        Gauge.builder("interest.payment.executor.queue.size", renewals) { it.queue.size.toDouble() }
            .tag("executor", "lease_renewal").register(metrics)
    }

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        if (!settings.enabled) return

        repeat(settings.concurrency) { schedulePoll(0) }
    }

    private fun schedulePoll(delayMillis: Long) {
        try {
            pool.schedule({
                val processed = capacity.tryAcquire() && runTick()
                schedulePoll(if (processed) 0 else settings.pollingInterval.toMillis())
            }, delayMillis, TimeUnit.MILLISECONDS)
        } catch (rejected: RejectedExecutionException) {
            if (!pool.isShutdown) throw rejected
        }
    }

    fun tick() {
        if (!capacity.tryAcquire()) return

        val task = try {
            pool.submit(Runnable { runTick() })
        } catch (rejected: RejectedExecutionException) {
            capacity.release()
            throw rejected
        }
        task.get()
    }

    private fun runTick(): Boolean =
        try {
            pollDuration.measure { jobs.activateOrGetActive()?.let(::processNextBatch) ?: false }
        } catch (error: RuntimeException) {
            reportPollFailure("activate_job", jobId = null, error)
            false
        } finally {
            capacity.release()
        }

    private fun processNextBatch(job: InterestJob): Boolean {
        val cutoff = job.cutoffDate
        val workerId = "$instanceId/${Thread.currentThread().name}"
        var operation = "claim_batch"

        return try {
            val batch = if (cutoff == null) emptyList() else {
                val acquired = phases.claimAcquisition.measure { claims.claimBatch(job.id, settings.batchSize, workerId) }
                batchFill.record(acquired.size.toDouble() / settings.batchSize)
                if (acquired.isEmpty()) emptyAcquisitions.increment()
                acquired
            }
            if (batch.isEmpty()) {
                operation = "finalize_job"
                phases.jobFinalization.measure { jobs.tryFinalize(job.id) }
                false
            } else {
                operation = "process_batch"
                batchDuration.measure {
                    processBatch(job.id, checkNotNull(cutoff), batch)
                }
                true
            }
        } catch (error: RuntimeException) {
            reportPollFailure(operation, job.id, error)
            false
        }
    }

    private fun processBatch(jobId: UUID, cutoff: LocalDate, batch: List<DepositClaim>) {
        val tokens = ConcurrentHashMap.newKeySet<UUID>()
        batch.mapTo(tokens) { it.identity.token }
        val byIdentity = batch.associateBy { it.identity }
        val interval = (settings.leaseDuration.toMillis() / 3).coerceAtLeast(1)

        val renewal = renewals.scheduleWithFixedDelay({
            try {
                val renewed = phases.leaseRenewal.measure { claims.renewActive(tokens.toSet()) }
                tokens.retainAll(renewed)
            } catch (error: RuntimeException) {
                reportPollFailure("renew_lease", jobId, error)
            }
        }, interval, interval, TimeUnit.MILLISECONDS)

        try {
            val results = deposits.processInterestBatch(batch, cutoff) { it.token in tokens }

            for (result in results) {
                metrics.counter("interest.payment.settlement", "outcome", result.outcome.name).increment()
                val failed = result.outcome == SettlementOutcome.STALE_VERSION ||
                    result.outcome == SettlementOutcome.TECHNICAL_FAILURE
                if (failed && result.claim.token in tokens) {
                    recordFailure(byIdentity.getValue(result.claim), result)
                }
            }
        } finally {
            renewal.cancel(false)
        }
    }

    private fun recordFailure(claim: DepositClaim, result: ProcessingResult) {
        val identity = claim.identity
        val reason = result.reason ?: result.outcome.name
        val details = result.failure
        val classification = details?.classification
            ?: if (result.retryable) FailureClassification.TRANSIENT else FailureClassification.PERMANENT
        val operation = when {
            reason.startsWith("snapshot_") -> "load_snapshot"
            reason == "invalid_calculator_input" -> "calculate_interest"
            else -> "settlement"
        }
        val finalAttempt = !result.retryable || claim.attempts >= settings.maxAttempts
        val mutation = if (finalAttempt) "mark_failed" else "schedule_retry"

        try {
            val delay = if (finalAttempt) null else retryDelayMillis(claim.attempts)
            val updated = if (delay == null) {
                claims.markFailed(identity, reason)
            } else {
                claims.scheduleRetry(identity, RetryDetails(claim.attempts, delay, reason))
            }

            if (!updated) {
                log.info(
                    "$LOG_ICON interest_claim_mutation_rejected jobId={} depositId={} period={} operation={} attempt={}",
                    identity.jobId, identity.depositId, identity.interestPeriod, mutation, claim.attempts,
                )
                return
            }

            val event = if (delay == null) log.atWarn() else log.atInfo()
            val eventName = if (delay == null) "interest_settlement_failed" else "interest_retry_scheduled"

            if (delay != null) {
                metrics.timer("interest.payment.retry.delay").record(delay, TimeUnit.MILLISECONDS)
            }
            details?.diagnosticStack?.let { event.setCause(it) }
            event.log(
                "$LOG_ICON $eventName jobId={} depositId={} period={} operation={} attempt={} classification={} sqlState={} type={} reason={} delayMs={}",
                identity.jobId, identity.depositId, identity.interestPeriod, operation, claim.attempts,
                classification, details?.sqlState, details?.exceptionType, reason, delay,
            )
        } catch (error: RuntimeException) {
            val failure = classifyOperationFailure(error)
            log.warn(
                "$LOG_ICON interest_claim_mutation_failed jobId={} depositId={} period={} operation={} attempt={} classification={} sqlState={} type={}",
                identity.jobId, identity.depositId, identity.interestPeriod, mutation, claim.attempts,
                failure.classification, failure.sqlState, failure.exceptionType, failure.diagnosticStack,
            )
        }
    }

    private fun reportPollFailure(operation: String, jobId: UUID?, error: RuntimeException) {
        val failure = classifyOperationFailure(error)
        metrics.counter("interest.payment.poll.failures").increment()
        log.warn(
            "$LOG_ICON interest_poll_failed jobId={} operation={} classification={} sqlState={} type={}",
            jobId, operation, failure.classification, failure.sqlState, failure.exceptionType, failure.diagnosticStack,
        )
    }

    private fun retryDelayMillis(attempt: Int): Long {
        val maximum = settings.maxRetryDelay.toMillis()
        var delay = settings.initialRetryDelay.toMillis()

        repeat(minOf(attempt - 1, Long.SIZE_BITS)) {
            delay = if (delay > maximum / 2) maximum else delay * 2
        }

        return (delay * ThreadLocalRandom.current().nextDouble(0.8, 1.2)).toLong().coerceIn(1, maximum)
    }

    @PreDestroy
    fun stop() {
        pool.shutdown()
        try {
            if (!pool.awaitTermination(5, TimeUnit.SECONDS)) pool.shutdownNow()
        } finally {
            renewals.shutdownNow()
        }
    }
}
