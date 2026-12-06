package org.ikigaidigital.adapter

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.ikigaidigital.interest.CalculatorAdapter
import org.ikigaidigital.interest.DepositClaim
import org.ikigaidigital.interest.PreparedDeposit
import org.ikigaidigital.interest.RetryDetails
import org.ikigaidigital.interest.SettlementOutcome
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyList
import org.mockito.Mockito.doAnswer
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Suppress("INVALID_CHARACTERS")
class InterestConcurrencyIT : PostgresAcceptanceTest() {
    @Test
    @JvmName("db05")
    @DisplayName("[DB-05]allows only one reservation when two workers compete for one deposit")
    final fun `[DB-05]allows only one reservation when two workers compete for one deposit`() {
        deposit()
        val job = active()

        assertCompetingClaims(job)
    }

    @Test
    @JvmName("db07")
    @DisplayName("[DB-07]allows only one processing job when coordinators activate concurrently")
    final fun `[DB-07]allows only one processing job when coordinators activate concurrently`() {
        val first = jobs.submit(feb).operationId
        val second = jobs.submit(mar).operationId

        assertConcurrentActivation(first, second)
    }

    @Test
    @JvmName("con02")
    @DisplayName("[CON-02]commits two deposits independently when the third conflicts and retries only the conflict")
    final fun `[CON-02]commits two deposits independently when the third conflicts and retries only the conflict`() {
        deposit(1)
        deposit(2)
        deposit(3)
        val job = active()
        assertSingleConflict(job)
    }

    @Test
    @JvmName("con03")
    @DisplayName("[CON-03]allows only the current claim token to settle after lease recovery")
    final fun `[CON-03]allows only the current claim token to settle after lease recovery`() {
        deposit()
        val job = active()
        val stale = claim(job)
        expire(1)
        val current = claim(job, "replacement")

        assertFencedSettlement(stale, current)
        assertState(1, "12010.00", feb, feb, 6)
        assertThat(claimRows()).isZero()
    }

    @Test
    @JvmName("con04")
    @DisplayName("[CON-04]prevents March from overtaking an unresolved February claim")
    final fun `[CON-04]prevents March from overtaking an unresolved February claim`() {
        deposit()
        val job = active(mar)
        val february = claim(job)
        val march = february.copy(identity = february.identity.copy(interestPeriod = mar))

        val attempt = service.processInterestBatch(listOf(march), mar).single()

        assertThat(attempt.outcome).isNotEqualTo(SettlementOutcome.SETTLED)
        assertState(1, "12000.00", jan, jan, 5)
        assertThat(claimRows()).isEqualTo(1)
        assertThat(claims.claimBatch(job, 1, "other")).isEmpty()
    }

    @Test
    @JvmName("con05")
    @DisplayName("[CON-05]preserves the prior watermark when a zero interest calculation uses a stale version")
    final fun `[CON-05]preserves the prior watermark when a zero interest calculation uses a stale version`() {
        deposit(plan = "unknown")
        val job = active()
        val claim = claim(job)
        afterCalculationWithdraw(1)

        val result = service.processInterestBatch(listOf(claim), feb).single()

        assertThat(result.outcome).isEqualTo(SettlementOutcome.STALE_VERSION)
        assertState(1, "10000.00", jan, jan, 6)
        assertThat(claimRows()).isEqualTo(1)
    }

    @Test
    @JvmName("con06")
    @DisplayName("[CON-06]commits a concurrent withdrawal while calculation is paused and rejects the stale result")
    final fun `[CON-06]commits a concurrent withdrawal while calculation is paused and rejects the stale result`() {
        deposit()
        val job = active()
        val claim = claim(job)

        assertWithdrawalDuringCalculation(claim)
        assertState(1, "10000.00", jan, jan, 6)
    }

    @Test
    @JvmName("con07")
    @DisplayName("[CON-07]rolls back movement and financial state in the JDBC withdrawal fixture")
    final fun `[CON-07]rolls back movement and financial state in the JDBC withdrawal fixture`() {
        deposit()

        assertWithdrawalRolledBack()
        assertState(1, "12000.00", jan, jan, 5)
        assertThat(count("withdrawals")).isZero()
    }

    @Test
    @JvmName("con09")
    @DisplayName("[CON-09]rejects replay after a fresh owner has already committed the period")
    final fun `[CON-09]rejects replay after a fresh owner has already committed the period`() {
        deposit()
        val job = active()
        val first = claim(job)
        expire(1)
        val second = claim(job, "fresh")
        assertThat(service.processInterestBatch(listOf(second), feb).single().outcome)
            .isEqualTo(SettlementOutcome.SETTLED)

        val replay = service.processInterestBatch(listOf(first), feb).single()
        assertThat(replay.outcome).isIn(SettlementOutcome.ALREADY_RESOLVED, SettlementOutcome.STALE_CLAIM)
        assertState(1, "12010.00", feb, feb, 6)
        assertThat(claimRows()).isZero()
    }

    @MockitoSpyBean private lateinit var calculator: CalculatorAdapter

    private fun assertCompetingClaims(job: java.util.UUID) {
        val (left, right) = concurrent(
            { claims.claimBatch(job, 1, "first") },
            { claims.claimBatch(job, 1, "second") },
        )
        assertThat(left + right).hasSize(1)
        assertThat((left + right).single().identity.depositId).isEqualTo(1)
        assertThat(claimRows()).isEqualTo(1)
    }

    private fun assertConcurrentActivation(first: java.util.UUID, second: java.util.UUID) {
        val (left, right) = concurrent({ jobs.activateOrGetActive() }, { jobs.activateOrGetActive() })
        assertThat(left?.id).isEqualTo(right?.id)
        assertThat(left?.id).isIn(first, second)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM interest_payment_jobs WHERE status = 'PROCESSING'",
            Int::class.javaObjectType)).isEqualTo(1)
        val pending = if (left?.id == first) second else first
        assertThat(jobStatus(pending)).isEqualTo("PENDING")
    }

    private fun assertSingleConflict(job: java.util.UUID) {
        val batch = claims.claimBatch(job, 3, "batch")
        assertThat(batch).hasSize(3)
        afterCalculationWithdraw(2)

        val outcomes = service.processInterestBatch(batch, feb).associate { it.claim.depositId to it.outcome }

        assertThat(outcomes).containsExactlyInAnyOrderEntriesOf(mapOf(
            1 to SettlementOutcome.SETTLED, 2 to SettlementOutcome.STALE_VERSION, 3 to SettlementOutcome.SETTLED,
        ))
        assertState(1, "12010.00", feb, feb, 6)
        assertState(2, "10000.00", jan, jan, 6)
        assertState(3, "12010.00", feb, feb, 6)
        assertThat(claimRows()).isEqualTo(1)
        val conflicted = batch.single { it.identity.depositId == 2 }
        claims.scheduleRetry(conflicted.identity, RetryDetails(conflicted.attempts, Instant.EPOCH, "version conflict"))
        val retry = claims.claimBatch(job, 3, "retry")
        assertThat(retry.map { it.identity.depositId }).containsExactly(2)
        assertThat(service.processInterestBatch(retry, feb).single().outcome).isEqualTo(SettlementOutcome.SETTLED)
        assertState(2, "10010.00", feb, feb, 7)
    }

    private fun assertFencedSettlement(stale: DepositClaim, current: DepositClaim) {
        assertThat(current.identity.token).isNotEqualTo(stale.identity.token)
        val (old, fresh) = concurrent(
            { service.processInterestBatch(listOf(stale), feb).single() },
            { service.processInterestBatch(listOf(current), feb).single() },
        )
        assertThat(old.outcome).isNotEqualTo(SettlementOutcome.SETTLED)
        assertThat(fresh.outcome).isEqualTo(SettlementOutcome.SETTLED)
    }

    private fun afterCalculationWithdraw(depositId: Int) {
        val armed = java.util.concurrent.atomic.AtomicBoolean(true)
        doAnswer { invocation ->
            val calculated = invocation.callRealMethod()
            if (armed.getAndSet(false)) withdraw(1, depositId, "2000.00", date("2026-03-15"))
            calculated
        }.`when`(calculator).calculate(anyList<PreparedDeposit>(), any(LocalDate::class.java) ?: feb)
    }

    private fun assertWithdrawalDuringCalculation(claim: DepositClaim) {
        val calculating = CountDownLatch(1)
        val resume = CountDownLatch(1)
        doAnswer { invocation ->
            calculating.countDown()
            check(resume.await(10, TimeUnit.SECONDS))
            invocation.callRealMethod()
        }.`when`(calculator).calculate(anyList<PreparedDeposit>(), any(LocalDate::class.java) ?: feb)

        val threads = Executors.newFixedThreadPool(2)
        try {
            val result = threads.submit<SettlementOutcome> { service.processInterestBatch(listOf(claim), feb).single().outcome }
            check(calculating.await(10, TimeUnit.SECONDS))
            threads.submit { withdraw(1, 1, "2000.00", date("2026-03-15")) }.get(5, TimeUnit.SECONDS)
            assertState(1, "10000.00", jan, jan, 6)
            resume.countDown()
            assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(SettlementOutcome.STALE_VERSION)
        } finally {
            resume.countDown()
            threads.shutdownNow()
            check(threads.awaitTermination(10, TimeUnit.SECONDS))
        }
    }

    private fun assertWithdrawalRolledBack() {
        val failure = assertThrows<IllegalStateException> {
            withdraw(1, 1, "2000.00", date("2026-03-15"), abort = true)
        }
        assertThat(failure.message).isEqualTo("test withdrawal rollback")
    }
}
