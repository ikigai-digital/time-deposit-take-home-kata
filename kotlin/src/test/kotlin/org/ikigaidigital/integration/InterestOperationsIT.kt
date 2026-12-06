package org.ikigaidigital.integration

import com.zaxxer.hikari.HikariDataSource
import io.micrometer.core.instrument.MeterRegistry
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import org.assertj.core.api.Assertions.assertThat
import org.ikigaidigital.repository.DepositClaimRepository
import org.ikigaidigital.domain.CalculatorAdapter
import org.ikigaidigital.domain.PreparedDeposit
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyList
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mockingDetails
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean

@Suppress("INVALID_CHARACTERS")
class InterestOperationsIT : PostgresAcceptanceTest() {
    @Test
    @JvmName("ops01")
    @DisplayName("[OPS-01]limits each claim and calculator batch to two and settles all five deposits")
    final fun `[OPS-01]limits each claim and calculator batch to two and settles all five deposits`() {
        val batchTimer = metrics.timer("interest.payment.batch")
        val jobTimer = metrics.timer("interest.payment.job.duration", "status", "COMPLETED")
        val batchesBefore = batchTimer.count()
        val jobsBefore = jobTimer.count()

        seedBatch(5)
        val job = active()
        drain(job)
        jobs.tryFinalize(job)

        assertObservedBatchLimits()
        assertSettledBatch(5)
        assertThat(claimRows()).isZero()
        assertThat(batchTimer.count() - batchesBefore).isEqualTo(3L)
        assertThat(jobTimer.count() - jobsBefore).isEqualTo(1L)
    }

    @Test
    @JvmName("ops02")
    @DisplayName("[OPS-02]bounds concurrent work and database connections while more deposits are waiting")
    final fun `[OPS-02]bounds concurrent work and database connections while more deposits are waiting`() {
        seedBatch(8)
        val job = active()
        assertBoundedConcurrency(job)

        assertSettledBatch(8)
    }

    @Test
    @JvmName("ops03")
    @DisplayName("[OPS-03]fails startup for invalid batch size concurrency and retry settings")
    final fun `[OPS-03]fails startup for invalid batch size concurrency and retry settings`() {
        assertInvalidSetting("batch-size", "batchSize")
        assertInvalidSetting("concurrency", "concurrency")
        assertInvalidSetting("max-attempts", "maxAttempts")
    }

    @MockitoSpyBean private lateinit var calculator: CalculatorAdapter
    @MockitoSpyBean private lateinit var claimRepository: DepositClaimRepository
    @Autowired private lateinit var source: DataSource
    @Autowired private lateinit var metrics: MeterRegistry

    private fun seedBatch(size: Int) {
        for (id in 1..size) deposit(id)
    }

    private fun assertSettledBatch(size: Int) {
        for (id in 1..size) assertState(id, "12010.00", feb, feb, 6)
    }

    private fun assertObservedBatchLimits() {
        val claimCalls = mockingDetails(claimRepository).invocations.filter { it.method.name == "claimBatch" }
        assertThat(claimCalls.map { it.getArgument<Int>(1) }).isNotEmpty.allMatch { it in 1..2 }
        val calculationCalls = mockingDetails(calculator).invocations.filter { it.method.name == "calculate" }
        val batchSizes = calculationCalls.map { it.getArgument<List<PreparedDeposit>>(0).size }
        assertThat(batchSizes).isNotEmpty.allMatch { it in 1..2 }
        assertThat(batchSizes.sum()).isEqualTo(5)
    }

    private fun assertBoundedConcurrency(job: UUID) {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val calculatorThreads = ConcurrentHashMap.newKeySet<Thread>()
        val bothWorkers = CountDownLatch(2)
        val release = CountDownLatch(1)
        doAnswer { invocation ->
            calculatorThreads.add(Thread.currentThread())
            peak.accumulateAndGet(active.incrementAndGet(), Integer::max)
            bothWorkers.countDown()
            try {
                check(release.await(10, TimeUnit.SECONDS))
                invocation.callRealMethod()
            } finally {
                active.decrementAndGet()
            }
        }.`when`(calculator).calculate(anyList(), any(LocalDate::class.java) ?: feb)

        val callers = Executors.newFixedThreadPool(6)
        try {
            val ticks = (1..6).map { callers.submit { worker.tick() } }
            check(bothWorkers.await(10, TimeUnit.SECONDS)) { "Two configured workers never reached calculation" }
            assertThat(peak.get()).isEqualTo(2)
            assertThat(source.unwrap(HikariDataSource::class.java).hikariPoolMXBean.totalConnections).isLessThanOrEqualTo(6)
            release.countDown()
            ticks.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            release.countDown()
            callers.shutdownNow()
            check(callers.awaitTermination(10, TimeUnit.SECONDS))
        }
        drain(job)
        assertThat(peak.get()).isEqualTo(2)
        assertThat(calculatorThreads).hasSize(2)
    }

    private fun assertInvalidSetting(property: String, bindingName: String) {
        val failure = assertThrows<Exception> {
            application("--interest-payment.worker.enabled=true", "--interest-payment.worker.$property=0").use { }
        }
        assertThat(failure.stackTraceToString().replace("-", "").lowercase())
            .contains(bindingName.lowercase())
    }
}
