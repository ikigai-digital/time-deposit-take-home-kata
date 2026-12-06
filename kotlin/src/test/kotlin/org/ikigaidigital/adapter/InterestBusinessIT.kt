package org.ikigaidigital.adapter

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.ikigaidigital.interest.CalculatorAdapter
import org.ikigaidigital.interest.HistoricalBalanceResolver
import org.ikigaidigital.interest.PreparedDeposit
import org.mockito.Mockito.mockingDetails
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.time.LocalDate

@Suppress("INVALID_CHARACTERS")
class InterestBusinessIT : PostgresAcceptanceTest() {
    @Test
    @JvmName("bus05")
    @DisplayName("[BUS-05]keeps the submitted cutoff when polling crosses into a new month")
    final fun `[BUS-05]keeps the submitted cutoff when polling crosses into a new month`() {
        deposit()
        clock.set("2026-04-30T23:59:59Z")
        val job = jobs.submit(null)
        assertThat(job.effectiveCutoffDate).isEqualTo(mar)
        clock.set("2026-05-01T00:00:01Z")

        drain(job.operationId)

        assertThat(jobCutoff(job.operationId)).isEqualTo(mar)
        assertState(1, "12020.01", mar, mar, 7)
    }

    @Test
    @JvmName("bus07")
    @DisplayName("[BUS-07]advances the initial ineligible month and credits the next eligible month")
    final fun `[BUS-07]advances the initial ineligible month and credits the next eligible month`() {
        deposit(opened = date("2026-01-10"), watermark = null, version = 0)
        val job = active(feb)
        settleNext(job, jan)
        assertState(1, "12000.00", jan, null, 1)

        settleNext(job, feb)
        assertState(1, "12010.00", feb, feb, 2)
    }

    @Test
    @JvmName("bus08")
    @DisplayName("[BUS-08]uses each historical Student age and resolves periods after expiry without credit")
    final fun `[BUS-08]uses each historical Student age and resolves periods after expiry without credit`() {
        deposit(plan = "student", opened = date("2025-03-01"), paid = jan)
        val job = active(apr)
        settleNext(job, feb)
        assertState(1, "12030.00", feb, feb, 6)

        settleNext(job, mar)
        settleNext(job, apr)
        assertState(1, "12030.00", apr, feb, 8)
        assertThat(claims.claimBatch(job, 2, "other")).isEmpty()
    }

    @Test
    @JvmName("bus09")
    @DisplayName("[BUS-09]advances expired unknown and rounded zero deposits through the cutoff")
    final fun `[BUS-09]advances expired unknown and rounded zero deposits through the cutoff`() {
        deposit(1, plan = "student")
        deposit(2, plan = "unknown", paid = null)
        deposit(3, balance = "0.01")
        val job = active(mar)
        drain(job)

        assertState(1, "12000.00", mar, jan, 7)
        assertState(2, "12000.00", mar, null, 7)
        assertState(3, "0.01", mar, jan, 7)
        assertThat(claimRows()).isZero()
        assertThat(jobStatus(job)).isEqualTo("COMPLETED")
    }

    @Test
    @JvmName("bus10")
    @DisplayName("[BUS-10]compounds three missed months in financial order")
    final fun `[BUS-10]compounds three missed months in financial order`() {
        deposit()
        val job = active(apr)

        settleNext(job, feb)
        assertState(1, "12010.00", feb, feb, 6)
        settleNext(job, mar)
        assertState(1, "12020.01", mar, mar, 7)
        settleNext(job, apr)
        assertState(1, "12030.03", apr, apr, 8)
    }

    @Test
    @JvmName("bus11")
    @DisplayName("[BUS-11]settles only February and March when April has not closed")
    final fun `[BUS-11]settles only February and March when April has not closed`() {
        deposit()
        clock.set("2026-04-30T18:00:00Z")
        val job = jobs.submit(apr)

        drain(job.operationId)

        assertThat(jobCutoff(job.operationId)).isEqualTo(mar)
        assertState(1, "12020.01", mar, mar, 7)
    }

    @Test
    @JvmName("bus12")
    @DisplayName("[BUS-12]compounds actual credits and preserves posted withdrawals during catch up")
    final fun `[BUS-12]compounds actual credits and preserves posted withdrawals during catch up`() {
        val job = withdrawalFixture()
        settleNext(job, feb)
        assertState(1, "8509.17", feb, feb, 9)
        settleNext(job, mar)
        assertState(1, "8516.68", mar, mar, 10)
        settleNext(job, apr)
        assertState(1, "8523.78", apr, apr, 11)
        assertThat(count("withdrawals")).isEqualTo(3)
    }

    @Test
    @JvmName("bus14")
    @DisplayName("[BUS-14]includes the close date withdrawal when settling the historical period")
    final fun `[BUS-14]includes the close date withdrawal when settling the historical period`() {
        deposit(balance = "9500.00")
        withdraw(1, 1, "500.00", feb)
        withdraw(2, 1, "1000.00", date("2026-03-01"))
        val job = active(feb)

        settleNext(job, feb)

        assertState(1, "8007.50", feb, feb, 8)
        assertThat(count("withdrawals")).isEqualTo(2)
    }

    @Test
    @JvmName("bus15")
    @DisplayName("[BUS-15]reverses all subsequent movements for the matching deposit only")
    final fun `[BUS-15]reverses all subsequent movements for the matching deposit only`() {
        deposit(1, balance = "9700.00")
        deposit(2)
        withdraw(10, 1, "1000.00", date("2026-03-01"))
        withdraw(11, 1, "700.00", date("2026-05-10"))
        withdraw(12, 2, "2000.00", date("2026-03-01"))
        val job = active(feb)

        settleNext(job, feb)

        assertState(1, "8008.08", feb, feb, 8)
        assertState(2, "10000.00", jan, jan, 6)
    }

    @Test
    @JvmName("bus16")
    @DisplayName("[BUS-16]keeps prior credit and uses a normal withdrawal in the next closing balance")
    final fun `[BUS-16]keeps prior credit and uses a normal withdrawal in the next closing balance`() {
        deposit()
        val februaryJob = active(feb)
        drain(februaryJob)
        assertState(1, "12010.00", feb, feb, 6)
        withdraw(1, 1, "2010.00", date("2026-03-10"))

        val marchJob = active(mar)
        drain(marchJob)

        assertState(1, "10008.33", mar, mar, 8)
        assertThat(count("withdrawals")).isEqualTo(1)
    }

    @Test
    @JvmName("bus17")
    @DisplayName("[BUS-17]reconstructs literal closing balances from a controlled withdrawal fixture")
    final fun `[BUS-17]reconstructs literal closing balances from a controlled withdrawal fixture`() {
        val job = withdrawalFixture()
        val claim = claim(job)
        val snapshot = deposits.loadForClaims(listOf(claim)).single()

        assertThat(snapshot.bookedBalance).isEqualByComparingTo("8500.00")
        assertThat(snapshot.withdrawals.mapAmounts()).containsExactlyInAnyOrder("2000.00", "500.00")
        assertThat(history.resolve(snapshot, feb)).isEqualByComparingTo("11000.00")
    }

    @Test
    @JvmName("bus18")
    @DisplayName("[BUS-18]does not credit again when the same cutoff is submitted after settlement")
    final fun `[BUS-18]does not credit again when the same cutoff is submitted after settlement`() {
        deposit()
        val first = jobs.submit(date("2026-03-01"))
        drain(first.operationId)

        val duplicate = jobs.submit(date("2026-03-07"))

        assertThat(duplicate.operationId).isEqualTo(first.operationId)
        assertThat(duplicate.status.name).isEqualTo("COMPLETED")
        assertThat(jobRows()).isEqualTo(1)
        assertThat(claimRows()).isZero()
        assertState(1, "12010.00", feb, feb, 6)
    }

    @Test
    @JvmName("bus19")
    @DisplayName("[BUS-19]settles oldest periods first and makes an older request a no op")
    final fun `[BUS-19]settles oldest periods first and makes an older request a no op`() {
        deposit()
        val aprilJob = active(apr)
        val februaryJob = jobs.submit(feb).operationId
        settleNext(aprilJob, feb)
        settleNext(aprilJob, mar)
        settleNext(aprilJob, apr)

        drain(aprilJob)
        drain(februaryJob)

        assertState(1, "12030.03", apr, apr, 8)
        assertThat(jobStatus(februaryJob)).isEqualTo("COMPLETED")
    }

    @Test
    @JvmName("bus20")
    @DisplayName("[BUS-20]blocks later periods for a failed deposit while other deposits settle")
    final fun `[BUS-20]blocks later periods for a failed deposit while other deposits settle`() {
        deposit(1)
        deposit(2)
        val job = active(apr)
        val failed = claim(job)
        assertThat(failed.identity.depositId).isEqualTo(1)
        claims.markFailed(failed.identity, "test failure")

        drain(job)

        assertState(1, "12000.00", jan, jan, 5)
        assertState(2, "12030.03", apr, apr, 8)
        assertThat(claimStatus(1)).isEqualTo("FAILED")
    }

    @Test
    @JvmName("bus21")
    @DisplayName("[BUS-21]leaves a deposit opened after cutoff unclaimed and untouched")
    final fun `[BUS-21]leaves a deposit opened after cutoff unclaimed and untouched`() {
        deposit(opened = date("2026-03-01"), watermark = null, version = 0)
        val job = active(feb)

        assertThat(claims.claimBatch(job, 10, "worker")).isEmpty()
        drain(job)

        assertState(1, "12000.00", null, null, 0)
        assertThat(claimRows()).isZero()
    }

    @Test
    @JvmName("bus23")
    @DisplayName("[BUS-23]calls the calculator with separate subsets for different financial dates")
    final fun `[BUS-23]calls the calculator with separate subsets for different financial dates`() {
        deposit(1, opened = date("2026-01-20"), watermark = null, version = 0)
        deposit(2)
        val job = active(feb)
        val batch = claims.claimBatch(job, 2, "worker")
        assertThat(batch).hasSize(2)

        service.processInterestBatch(batch, feb)

        assertThat(calculatorBatches()).containsExactlyInAnyOrder(jan to listOf(1), feb to listOf(2))
        assertState(1, "12000.00", jan, null, 1)
        assertState(2, "12010.00", feb, feb, 6)
    }

    @Test
    @JvmName("bus24")
    @DisplayName("[BUS-24]keeps reconstructed principal detached even when settlement is rejected")
    final fun `[BUS-24]keeps reconstructed principal detached even when settlement is rejected`() {
        deposit(balance = "9000.00")
        withdraw(1, 1, "1000.00", date("2026-03-01"))
        val job = active(feb)
        val stale = claim(job)
        expire(1)

        service.processInterestBatch(listOf(stale), feb)

        assertState(1, "8000.00", jan, jan, 6)
        assertThat(count("withdrawals")).isEqualTo(1)
        assertThat(claimRows()).isEqualTo(1)
    }

    @MockitoSpyBean private lateinit var calculator: CalculatorAdapter
    @Autowired private lateinit var history: HistoricalBalanceResolver

    private fun settleNext(job: java.util.UUID, period: LocalDate) {
        val claim = claim(job)
        assertThat(claim.identity.interestPeriod).isEqualTo(period)
        assertThat(service.processInterestBatch(listOf(claim), period).single().outcome.name).isEqualTo("SETTLED")
    }

    private fun withdrawalFixture(): java.util.UUID {
        deposit()
        withdraw(1, 1, "1000.00", date("2026-02-15"))
        withdraw(2, 1, "2000.00", date("2026-03-10"))
        withdraw(3, 1, "500.00", date("2026-04-12"))
        return active(apr)
    }

    private fun List<org.ikigaidigital.interest.Withdrawal>.mapAmounts() = map { it.amount.setScale(2).toPlainString() }

    private fun calculatorBatches(): List<Pair<LocalDate, List<Int>>> = mockingDetails(calculator).invocations
        .filter { it.method.name == "calculate" }
        .map { invocation ->
            invocation.getArgument<LocalDate>(1) to
                invocation.getArgument<List<PreparedDeposit>>(0).map { it.snapshot.id }
        }
}
