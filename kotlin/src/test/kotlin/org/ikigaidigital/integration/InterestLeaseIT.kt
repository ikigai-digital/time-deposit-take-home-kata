package org.ikigaidigital.integration

import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.ikigaidigital.domain.CalculatorAdapter
import org.ikigaidigital.domain.PreparedDeposit
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyList
import org.mockito.Mockito.doAnswer
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@TestPropertySource(properties = ["interest-payment.worker.lease-duration=1500ms"])
class InterestLeaseIT : PostgresAcceptanceTest() {
    @MockitoSpyBean private lateinit var calculator: CalculatorAdapter

    @Test
    fun slowBatchOutlivesItsOriginalLeasesWithoutReacquiringClaims() {
        deposit(1)
        deposit(2)
        val job = active()

        doAnswer { invocation ->
            val batch = invocation.getArgument<List<PreparedDeposit>>(0)
            val originalExpiry = batch.maxOf { it.claim.leaseUntil }.atOffset(ZoneOffset.UTC)
            await().atMost(Duration.ofSeconds(6)).until {
                jdbc.queryForObject("SELECT clock_timestamp() > ?", Boolean::class.java, originalExpiry) == true
            }

            assertThat(claims.claimBatch(job, 2, "competing-worker")).isEmpty()
            invocation.callRealMethod()
        }.`when`(calculator).calculate(anyList(), any(LocalDate::class.java) ?: feb)

        worker.tick()
        jobs.tryFinalize(job)

        assertState(1, "12010.00", feb, feb, 6)
        assertState(2, "12010.00", feb, feb, 6)
        assertThat(claimRows()).isZero()
        assertThat(jobStatus(job)).isEqualTo("COMPLETED")
    }

    @Test
    fun renewalSkipsALockedClaimAndRenewsAnIndependentClaim() {
        deposit(1)
        deposit(2)
        val job = active()
        val held = claim(job)
        val available = claim(job)
        val locked = CountDownLatch(1)
        val renewed = CountDownLatch(1)

        concurrent(
            {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    jdbc.queryForObject(
                        "SELECT time_deposit_id FROM interest_payment_claims WHERE claim_token = ? FOR UPDATE",
                        Int::class.java, held.identity.token,
                    )
                    locked.countDown()
                    check(renewed.await(5, TimeUnit.SECONDS)) { "Renewal waited for the locked claim" }
                }
            },
            {
                check(locked.await(5, TimeUnit.SECONDS))
                try {
                    val live = claims.renewActive(setOf(held.identity.token, available.identity.token))
                    assertThat(live).containsExactlyInAnyOrder(held.identity.token, available.identity.token)
                    assertThat(leaseUntil(held.identity.depositId)).isEqualTo(held.leaseUntil.atOffset(ZoneOffset.UTC))
                    assertThat(leaseUntil(available.identity.depositId)).isAfter(available.leaseUntil.atOffset(ZoneOffset.UTC))
                } finally {
                    renewed.countDown()
                }
            },
        )
    }

    private fun leaseUntil(id: Int): OffsetDateTime = checkNotNull(jdbc.queryForObject(
        "SELECT lease_until FROM interest_payment_claims WHERE time_deposit_id = ?",
        OffsetDateTime::class.java, id,
    ))
}
