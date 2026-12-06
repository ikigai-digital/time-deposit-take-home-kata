package org.ikigaidigital.adapter

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.awaitility.Awaitility.await
import org.ikigaidigital.interest.DepositClaimRepository
import org.ikigaidigital.interest.InterestPaymentJobService
import org.ikigaidigital.interest.RetryDetails
import org.ikigaidigital.interest.SettlementOutcome
import org.ikigaidigital.interest.CalculatorAdapter
import org.ikigaidigital.interest.PreparedDeposit
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyList
import org.mockito.Mockito.doAnswer
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.time.LocalDate
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

@Suppress("INVALID_CHARACTERS")
class InterestRecoveryIT : PostgresAcceptanceTest() {
    @Test
    @JvmName("rec01")
    @DisplayName("[REC-01]reclaims a durable abandoned lease with a new token and incremented attempt")
    final fun `[REC-01]reclaims a durable abandoned lease with a new token and incremented attempt`() {
        deposit()
        val job = active()
        val abandoned = claim(job)
        assertThat(claimRows()).isEqualTo(1)
        assertThat(claims.claimBatch(job, 1, "other")).isEmpty()

        expire(1)
        val recovered = claim(job, "replacement")

        assertThat(recovered.identity.interestPeriod).isEqualTo(feb)
        assertThat(recovered.identity.token).isNotEqualTo(abandoned.identity.token)
        assertThat(recovered.attempts).isEqualTo(abandoned.attempts + 1)
        assertState(1, "12000.00", jan, jan, 5)
    }

    @Test
    @JvmName("rec03")
    @DisplayName("[REC-03]keeps a committed settlement idempotent after the application restarts")
    final fun `[REC-03]keeps a committed settlement idempotent after the application restarts`() {
        deposit()
        val job = active()
        val claim = claim(job)
        assertThat(service.processInterestBatch(listOf(claim), feb).single().outcome)
            .isEqualTo(SettlementOutcome.SETTLED)
        assertThat(claimRows()).isZero()

        assertRestartCannotClaimSettledPeriod(job)

        assertState(1, "12010.00", feb, feb, 6)
        assertThat(jobStatus(job)).isEqualTo("COMPLETED")
    }

    @Test
    @JvmName("rec04")
    @DisplayName("[REC-04]recovers an expired lease when retry metadata cannot commit after rollback")
    final fun `[REC-04]recovers an expired lease when retry metadata cannot commit after rollback`() {
        deposit()
        val job = active()
        val original = claim(job)

        assertRollbackBeforeRetryMetadata(job, original)
    }

    @Test
    @JvmName("rec05")
    @DisplayName("[REC-05]skips a retry until its due time and claims independent work")
    final fun `[REC-05]skips a retry until its due time and claims independent work`() {
        deposit(1)
        deposit(2)
        val job = active()
        val first = claim(job)
        postpone(first)
        val other = claim(job, "other")
        assertThat(other.identity.depositId).isEqualTo(2)
        assertThat(claims.claimBatch(job, 2, "third")).isEmpty()

        due(1)
        val retry = claim(job, "third")

        assertThat(retry.identity.depositId).isEqualTo(1)
        assertThat(retry.identity.token).isNotEqualTo(first.identity.token)
    }

    @Test
    @JvmName("rec06")
    @DisplayName("[REC-06]reloads a conflicted deposit and credits it exactly once within its retry budget")
    final fun `[REC-06]reloads a conflicted deposit and credits it exactly once within its retry budget`() {
        deposit()
        val job = active()
        assertTransientConflict(job)
        assertState(1, "10010.00", feb, feb, 7)
        assertThat(claimRows()).isZero()
    }

    @Test
    @JvmName("rec07")
    @DisplayName("[REC-07]retains an exhausted failed claim and lets independent deposits finish")
    final fun `[REC-07]retains an exhausted failed claim and lets independent deposits finish`() {
        deposit(1)
        deposit(2)
        val job = active(mar)

        assertRetryBudgetExhausted(job)

        assertThat(claimStatus(1)).isEqualTo("FAILED")
        assertState(1, "12000.00", jan, jan, 5)
        assertState(2, "12020.01", mar, mar, 7)
        assertThat(jobStatus(job)).isEqualTo("COMPLETED_WITH_FAILURES")
    }

    @Test
    @JvmName("rec08")
    @DisplayName("[REC-08]fences an expired owner from retry failure and financial writes")
    final fun `[REC-08]fences an expired owner from retry failure and financial writes`() {
        deposit()
        val job = active()
        val first = claim(job)
        expire(1)
        val replacement = claim(job, "replacement")

        claims.scheduleRetry(first.identity, RetryDetails(first.attempts, Instant.EPOCH, "old owner"))
        claims.markFailed(first.identity, "old owner")
        assertThat(claims.renew(first.identity)).isFalse()
        assertThat(service.processInterestBatch(listOf(first), feb).single().outcome)
            .isNotEqualTo(SettlementOutcome.SETTLED)

        assertThat(claimStatus(1)).isEqualTo("CLAIMED")
        assertThat(currentToken(1)).isEqualTo(replacement.identity.token)
        assertState(1, "12000.00", jan, jan, 5)
    }

    @Test
    @JvmName("rec09")
    @DisplayName("[REC-09]keeps a job processing when discovery is empty but a live claim exists")
    final fun `[REC-09]keeps a job processing when discovery is empty but a live claim exists`() {
        deposit()
        val job = active()
        claim(job)

        assertThat(claims.claimBatch(job, 2, "other")).isEmpty()
        jobs.tryFinalize(job)

        assertThat(jobStatus(job)).isEqualTo("PROCESSING")
        assertThat(claimStatus(1)).isEqualTo("CLAIMED")
    }

    @Test
    @JvmName("rec10")
    @DisplayName("[REC-10]defers completion while a delayed retry or recoverable expired lease remains")
    final fun `[REC-10]defers completion while a delayed retry or recoverable expired lease remains`() {
        deposit()
        val job = active()
        postpone(claim(job))
        jobs.tryFinalize(job)
        assertThat(jobStatus(job)).isEqualTo("PROCESSING")

        due(1)
        val due = claim(job, "retry")
        assertThat(due.identity.interestPeriod).isEqualTo(feb)
        expire(1)
        jobs.tryFinalize(job)
        assertThat(jobStatus(job)).isEqualTo("PROCESSING")
        drain(job)

        assertState(1, "12010.00", feb, feb, 6)
        assertThat(jobStatus(job)).isEqualTo("COMPLETED")
    }

    @Test
    @JvmName("rec11")
    @DisplayName("[REC-11]completes with failures when only durable failed work remains")
    final fun `[REC-11]completes with failures when only durable failed work remains`() {
        deposit()
        val job = active(mar)
        val first = claim(job)
        claims.markFailed(first.identity, "retained failure")

        jobs.tryFinalize(job)

        assertThat(jobStatus(job)).isEqualTo("COMPLETED_WITH_FAILURES")
        assertThat(claimStatus(1)).isEqualTo("FAILED")
        assertThat(currentToken(1)).isEqualTo(first.identity.token)
        assertThat(lastError(1)).isEqualTo("retained failure")
        assertState(1, "12000.00", jan, jan, 5)
    }

    @Test
    @JvmName("rec12")
    @DisplayName("[REC-12]resumes the original unresolved period after explicit operator recovery")
    final fun `[REC-12]resumes the original unresolved period after explicit operator recovery`() {
        deposit()
        val job = active(mar)
        val failed = claim(job)
        claims.markFailed(failed.identity, "operator investigates")
        jobs.tryFinalize(job)
        assertThat(jobStatus(job)).isEqualTo("COMPLETED_WITH_FAILURES")

        jdbc.update("UPDATE interest_payment_claims SET attempts = 3 WHERE time_deposit_id = 1")
        val otherJob = active(jan)
        assertThat(jobs.requestRecovery(job)).isFalse()
        assertThat(jobStatus(job)).isEqualTo("COMPLETED_WITH_FAILURES")
        assertThat(claimStatus(1)).isEqualTo("FAILED")
        assertThat(jobStatus(otherJob)).isEqualTo("PROCESSING")
        jobs.tryFinalize(otherJob)
        assertThat(jobStatus(otherJob)).isEqualTo("COMPLETED")

        assertThat(jobs.requestRecovery(job)).isTrue()
        assertThat(jobCutoff(job)).isEqualTo(mar)
        assertThat(lastError(1)).isEqualTo("operator investigates")
        val recovered = claim(job, "operator-approved")
        assertThat(recovered.identity.interestPeriod).isEqualTo(feb)
        assertThat(recovered.identity.token).isNotEqualTo(failed.identity.token)
        assertThat(recovered.attempts).isEqualTo(1)
        assertThat(service.processInterestBatch(listOf(recovered), mar).single().outcome)
            .isEqualTo(SettlementOutcome.SETTLED)
        assertState(1, "12010.00", feb, feb, 6)
        drain(job)
        assertState(1, "12020.01", mar, mar, 7)
    }

    @Test
    @JvmName("rec13")
    @DisplayName("[REC-13]preserves pending jobs retry metadata claims and completed progress across an actual context restart")
    final fun `[REC-13]preserves pending jobs retry metadata claims and completed progress across an actual context restart`() {
        deposit(1)
        deposit(2)
        assertDurableStateAfterRestart()
    }

    @Test
    @JvmName("rec14")
    @DisplayName("[REC-14]retries a transient PostgreSQL deadlock without rolling back earlier deposits")
    final fun `[REC-14]retries a transient PostgreSQL deadlock without rolling back earlier deposits`() {
        deposit(1)
        deposit(2)
        val job = active()
        assertRetryAfterDeadlock(job)
        assertState(1, "12010.00", feb, feb, 6)
        assertState(2, "12010.00", feb, feb, 6)
        assertThat(claimRows()).isZero()
    }

    private fun postpone(claim: org.ikigaidigital.interest.DepositClaim) {
        claims.scheduleRetry(claim.identity, RetryDetails(claim.attempts, Instant.parse("2099-01-01T00:00:00Z"), "transient"))
    }

    private fun currentToken(id: Int): UUID? =
        jdbc.queryForObject("SELECT claim_token FROM interest_payment_claims WHERE time_deposit_id = ?", UUID::class.java, id)

    private fun lastError(id: Int): String? =
        jdbc.queryForObject("SELECT last_error FROM interest_payment_claims WHERE time_deposit_id = ?", String::class.java, id)

    private fun assertRestartCannotClaimSettledPeriod(job: UUID) {
        application().use { restarted ->
            val repository = restarted.getBean(DepositClaimRepository::class.java)
            assertThat(repository.claimBatch(job, 1, "restarted")).isEmpty()
            restarted.getBean(InterestPaymentJobService::class.java).tryFinalize(job)
        }
    }

    private fun assertRollbackBeforeRetryMetadata(job: UUID, original: org.ikigaidigital.interest.DepositClaim) {
        installFailure("time_deposits", "first_attempt_rollback", "NEW.id = 1", "40001") {
            assertThat(service.processInterestBatch(listOf(original), feb).single().outcome)
                .isEqualTo(SettlementOutcome.TECHNICAL_FAILURE)
        }
        installFailure(
            "interest_payment_claims", "retry_boundary",
            "NEW.status = 'RETRY_PENDING'", "40001",
        ) {
            val failure = org.junit.jupiter.api.assertThrows<org.springframework.dao.DataAccessException> {
                claims.scheduleRetry(original.identity, RetryDetails(original.attempts, Instant.EPOCH, "test"))
            }
            assertThat(failure).hasStackTraceContaining("test injected database failure")
            assertThat(claimStatus(1)).isEqualTo("CLAIMED")
            assertThat(currentToken(1)).isEqualTo(original.identity.token)
            assertState(1, "12000.00", jan, jan, 5)
        }
        expire(1)
        drain(job)
        assertState(1, "12010.00", feb, feb, 6)
    }

    @MockitoSpyBean private lateinit var calculator: CalculatorAdapter

    private fun assertTransientConflict(job: UUID) {
        val firstCalculation = AtomicBoolean(true)
        val versions = ConcurrentLinkedQueue<Long>()
        doAnswer { invocation ->
            val batch = invocation.getArgument<List<PreparedDeposit>>(0)
            versions.add(batch.single().snapshot.version)
            val calculated = invocation.callRealMethod()
            if (firstCalculation.getAndSet(false)) withdraw(1, 1, "2000.00", date("2026-03-15"))
            calculated
        }.`when`(calculator).calculate(anyList<PreparedDeposit>(), any(LocalDate::class.java) ?: feb)

        worker.tick()
        await().atMost(Duration.ofSeconds(10)).until {
            jdbc.queryForList(
                "SELECT status FROM interest_payment_claims WHERE time_deposit_id = 1 AND next_attempt_at IS NOT NULL",
                String::class.java,
            ).singleOrNull() == "RETRY_PENDING"
        }
        assertState(1, "10000.00", jan, jan, 6)
        assertThat(versions).containsExactly(5L)

        due(1)
        drain(job)
        assertThat(versions).containsExactly(5L, 6L)
    }

    private fun assertRetryBudgetExhausted(job: UUID) {
        installFailure("time_deposits", "permanent_financial", "NEW.id = 1", "40P01") {
            for (attempt in 1..3) {
                await().atMost(Duration.ofSeconds(15)).until {
                    worker.tick()
                    val state = jdbc.queryForList(
                        "SELECT attempts, status FROM interest_payment_claims WHERE time_deposit_id = 1",
                    ).singleOrNull() ?: return@until false
                    (state["attempts"] as Number).toInt() >= attempt && state["status"] in setOf("RETRY_PENDING", "FAILED")
                }
                if (attempt < 3) {
                    assertThat(claimStatus(1)).isEqualTo("RETRY_PENDING")
                    due(1)
                }
            }
            drain(job)
        }
    }

    private fun assertDurableStateAfterRestart() {
        val (job, pending) = application().use { original ->
            val jobService = original.getBean(InterestPaymentJobService::class.java)
            val repository = original.getBean(DepositClaimRepository::class.java)
            val financial = original.getBean(org.ikigaidigital.interest.TimeDepositService::class.java)
            val job = jobService.submit(feb).operationId
            assertThat(jobService.activateOrGetActive()?.id).isEqualTo(job)
            val batch = repository.claimBatch(job, 2, "first-process").associateBy { it.identity.depositId }
            val first = batch.getValue(1)
            val second = batch.getValue(2)
            assertThat(financial.processInterestBatch(listOf(first), feb).single().outcome).isEqualTo(SettlementOutcome.SETTLED)
            repository.scheduleRetry(second.identity, RetryDetails(second.attempts, Instant.parse("2099-01-01T00:00:00Z"), "restart fixture"))
            job to jobService.submit(mar).operationId
        }
        application().use { restarted ->
            assertState(1, "12010.00", feb, feb, 6)
            assertState(2, "12000.00", jan, jan, 5)
            assertThat(jobStatus(job)).isEqualTo("PROCESSING")
            assertThat(jobStatus(pending)).isEqualTo("PENDING")
            assertThat(claimStatus(2)).isEqualTo("RETRY_PENDING")
            assertThat(claimRows()).isEqualTo(1)
            assertThat(lastError(2)).isEqualTo("restart fixture")
            assertThat(jdbc.queryForObject("SELECT next_attempt_at FROM interest_payment_claims WHERE time_deposit_id = 2",
                OffsetDateTime::class.java)?.toInstant()).isEqualTo(Instant.parse("2099-01-01T00:00:00Z"))
            assertThat(restarted.getBean(DepositClaimRepository::class.java).claimBatch(job, 2, "restarted")).isEmpty()
        }
    }

    private fun assertRetryAfterDeadlock(job: UUID) {
        installFailure("time_deposits", "transient_financial", "NEW.id = 2", "40P01") {
            await().atMost(Duration.ofSeconds(15)).until {
                worker.tick()
                state(1).period == feb && jdbc.queryForList(
                    "SELECT status FROM interest_payment_claims WHERE time_deposit_id = 2", String::class.java,
                ).singleOrNull() == "RETRY_PENDING"
            }
            assertState(1, "12010.00", feb, feb, 6)
            assertState(2, "12000.00", jan, jan, 5)
        }
        due(2)
        drain(job)
    }

    private fun installFailure(table: String, name: String, predicate: String, sqlState: String, scenario: () -> Unit) {
        jdbc.execute("""
            CREATE FUNCTION $name() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
                IF $predicate THEN
                    RAISE EXCEPTION 'test injected database failure' USING ERRCODE = '$sqlState';
                END IF;
                RETURN NEW;
            END;
            $$
            """.trimIndent())
        try {
            jdbc.execute("CREATE TRIGGER $name BEFORE UPDATE ON $table FOR EACH ROW EXECUTE FUNCTION $name()")
            try {
                scenario()
            } finally {
                jdbc.execute("DROP TRIGGER $name ON $table")
            }
        } finally {
            jdbc.execute("DROP FUNCTION $name()")
        }
    }
}
