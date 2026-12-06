package org.ikigaidigital.integration

import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.assertj.core.api.Assertions.assertThat
import org.ikigaidigital.repository.DepositClaimRepository
import org.ikigaidigital.repository.TimeDepositRepository
import org.ikigaidigital.service.InterestPaymentJobService
import org.ikigaidigital.service.TimeDepositService
import org.ikigaidigital.domain.SettlementCommand
import org.ikigaidigital.domain.SettlementOutcome
import org.ikigaidigital.domain.DepositClaim
import org.ikigaidigital.domain.HistoricalBalanceResolver
import org.ikigaidigital.domain.InterestJob
import org.ikigaidigital.domain.JobStatus
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["interest-payment.worker.enabled=false", "spring.datasource.hikari.maximum-pool-size=6"],
)
@Import(InterestPaymentPersistenceIT.ProbeConfiguration::class)
@Testcontainers
@Suppress("INVALID_CHARACTERS")
class InterestPaymentPersistenceIT {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var transactions: TransactionTemplate
    @Autowired private lateinit var transactionManager: PlatformTransactionManager
    @Autowired private lateinit var jobs: InterestPaymentJobService
    @Autowired private lateinit var claims: DepositClaimRepository
    @Autowired private lateinit var deposits: SnapshotProbe
    @Autowired private lateinit var service: TimeDepositService
    @Autowired private lateinit var history: HistoricalBalanceResolver

    @AfterEach
    fun clearCommittedFixtures() {
        deposits.afterRead.set(null)
        val schemaExists = jdbc.queryForObject(
            """
            SELECT count(*) = 4 FROM information_schema.tables
            WHERE table_schema = current_schema()
              AND table_name IN ('interest_payment_claims', 'interest_payment_jobs', 'withdrawals', 'time_deposits')
            """.trimIndent(),
            Boolean::class.javaObjectType,
        )
        if (schemaExists == true) {
            jdbc.execute("TRUNCATE interest_payment_claims, interest_payment_jobs, withdrawals, time_deposits")
        }
    }

    @Test
    @JvmName("db01")
    @DisplayName("[DB-01]migrates the required tables columns constraints and indexes on PostgreSQL")
    final fun `[DB-01]migrates the required tables columns constraints and indexes on PostgreSQL`() {
        assertThat(jdbc.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = current_schema()",
            String::class.java,
        )).contains("time_deposits", "withdrawals", "interest_payment_jobs", "interest_payment_claims")
        assertThat(jdbc.queryForList(
            """
            SELECT column_name FROM information_schema.columns
            WHERE table_schema = current_schema() AND table_name = 'time_deposits'
            """.trimIndent(),
            String::class.java,
        )).contains("plan_type", "balance", "opened_date", "last_interest_applied_date",
            "version", "last_interest_evaluated_period")
        assertThat(jdbc.queryForList(
            "SELECT indexname FROM pg_indexes WHERE schemaname = current_schema()",
            String::class.java,
        )).contains("idx_deposits_evaluation", "idx_withdrawals_deposit_date", "uq_jobs_cutoff",
            "uq_jobs_single_active", "idx_jobs_pending", "idx_claims_job", "idx_claims_retry", "idx_claims_expiry")
        assertThat(constraintDefinitions("interest_payment_claims"))
            .contains("PRIMARY KEY (time_deposit_id)")
        assertForeignKey("interest_payment_claims", "time_deposit_id", "time_deposits")
        assertForeignKey("interest_payment_claims", "job_id", "interest_payment_jobs")
        assertForeignKey("withdrawals", "time_deposit_id", "time_deposits")
    }

    @Test
    @JvmName("db02")
    @DisplayName("[DB-02]gives concurrent workers disjoint batches within the claim limit")
    final fun `[DB-02]gives concurrent workers disjoint batches within the claim limit`() {
        for (id in 1..4) {
            deposit(id)
        }

        assertConcurrentBatches(activeJob(february).id)
    }

    @Test
    @JvmName("db03")
    @DisplayName("[DB-03]skips a locked deposit while claiming other available work")
    final fun `[DB-03]skips a locked deposit while claiming other available work`() {
        deposit(1)
        deposit(2)

        assertWorkerSkipsLockedDeposit(activeJob(february).id)
    }

    @Test
    @JvmName("db04")
    @DisplayName("[DB-04]excludes a deposit whose durable claim was committed")
    final fun `[DB-04]excludes a deposit whose durable claim was committed`() {
        deposit(1)
        val jobId = activeJob(february).id

        assertThat(depositIds(claims.claimBatch(jobId, 2, "first"))).containsExactly(1)
        assertThat(claims.claimBatch(jobId, 2, "second")).isEmpty()
        assertThat(claimCount()).isEqualTo(1)
    }

    @Test
    @JvmName("db06")
    @DisplayName("[DB-06]claims only unresolved deposits at their next period through the cutoff")
    final fun `[DB-06]claims only unresolved deposits at their next period through the cutoff`() {
        val opened = date("2026-01-10")
        deposit(1, opened = opened, watermark = null, payment = null, version = 0)
        deposit(2)
        deposit(3, watermark = february, payment = february)
        deposit(4, watermark = march, payment = march)
        deposit(5, opened = date("2026-03-01"), watermark = null, payment = null, version = 0)
        val jobId = activeJob(february).id
        jdbc.update("UPDATE interest_payment_jobs SET scope_max_deposit_id = 5 WHERE id = ?", jobId)
        deposit(6)

        assertThat(claimedPeriods(claims.claimBatch(jobId, 10, "worker")))
            .containsExactlyInAnyOrder(1 to january, 2 to february)
        assertThat(claims.claimBatch(jobId, 10, "second")).isEmpty()
    }

    @Test
    @JvmName("bus09")
    @DisplayName("[BUS-09]resolves a rounded zero credit without updating the positive payment date")
    final fun `[BUS-09]resolves a rounded zero credit without updating the positive payment date`() {
        deposit(1, balance = "0.01")
        val claim = claimOne(february)

        assertSettled(claim)
        assertDeposit(1, "0.01", january, february, 6)
        assertThat(claimCount()).isZero()
        assertThat(claims.claimBatch(claim.identity.jobId, 1, "other")).isEmpty()
    }

    @Test
    @JvmName("bus13")
    @DisplayName("[BUS-13]credits only the historical interest delta and releases the settled claim")
    final fun `[BUS-13]credits only the historical interest delta and releases the settled claim`() {
        deposit(1, balance = "9000.00")
        postWithdrawal(1, "1000.00")
        val claim = claimOne(february)

        val snapshot = deposits.loadForClaims(listOf(claim)).single()
        assertThat(snapshot.bookedBalance).isEqualByComparingTo("8000.00")
        assertThat(history.resolve(snapshot, february)).isEqualByComparingTo("9000.00")
        assertSettled(claim)
        assertDeposit(1, "8007.50", february, february, 7)
        assertThat(claimCount()).isZero()
        assertThat(withdrawalAmount(1)).isEqualByComparingTo("1000.00")
    }

    @Test
    @JvmName("bus18")
    @DisplayName("[BUS-18]reuses the committed job when different request dates resolve to one cutoff")
    final fun `[BUS-18]reuses the committed job when different request dates resolve to one cutoff`() {
        val firstDate = date("2026-03-01")
        val first = jobs.submit(firstDate)
        val duplicate = jobs.submit(date("2026-03-03"))

        assertThat(first.status).isEqualTo(JobStatus.PENDING)
        assertThat(duplicate.operationId).isEqualTo(first.operationId)
        assertThat(jobCount()).isEqualTo(1)
        assertThat(jobDate(first.operationId, "requested_reference_date")).isEqualTo(firstDate)
        assertThat(jobDate(first.operationId, "cutoff_date")).isEqualTo(february)
        assertThat(claimCount()).isZero()
    }

    @Test
    @JvmName("con01")
    @DisplayName("[CON-01]rejects a stale financial snapshot after a withdrawal commits")
    final fun `[CON-01]rejects a stale financial snapshot after a withdrawal commits`() {
        deposit(1)
        val claim = claimOne(february)
        arrangeWithdrawalAfterSnapshot()

        val result = service.processInterestBatch(listOf(claim), february).single()

        assertThat(result.claim).isEqualTo(claim.identity)
        assertThat(result.outcome).isEqualTo(SettlementOutcome.STALE_VERSION)
        assertDeposit(1, "10000.00", january, january, 6)
        assertThat(claimCount()).isEqualTo(1)
        val fresh = deposits.loadForClaims(listOf(claim)).single()
        assertThat(fresh.version).isEqualTo(6L)
        assertThat(fresh.withdrawals.single().amount).isEqualByComparingTo("2000.00")
        assertThat(history.resolve(fresh, february)).isEqualByComparingTo("12000.00")

        jdbc.update("UPDATE interest_payment_claims SET lease_until = CURRENT_TIMESTAMP - INTERVAL '1 second'")
        val retry = claims.claimBatch(claim.identity.jobId, 1, "retry").single()
        assertThat(retry.identity.token).isNotEqualTo(claim.identity.token)
        assertSettled(retry)
        assertDeposit(1, "10010.00", february, february, 7)
        assertThat(claimCount()).isZero()
    }

    @Test
    @JvmName("con08")
    @DisplayName("[CON-08]rejects a wrong previous watermark even when the version matches")
    final fun `[CON-08]rejects a wrong previous watermark even when the version matches`() {
        deposit(1)
        val claim = claimOne(february)
        val command = SettlementCommand(claim.identity, 5, null, february, BigDecimal("10.00"))

        assertThat(deposits.updateFinancialState(command)).isFalse()
        assertDeposit(1, "12000.00", january, january, 5)
        assertThat(claimCount()).isEqualTo(1)
    }

    @Test
    @JvmName("rec02")
    @DisplayName("[REC-02]rolls back the financial write when claim deletion fails")
    final fun `[REC-02]rolls back the financial write when claim deletion fails`() {
        deposit(1)
        val claim = claimOne(february)

        assertRollbackOnClaimDeletion(claim)
    }

    private fun assertConcurrentBatches(jobId: UUID) {
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(2)
        try {
            val first = workers.submit<List<Int>> { claimOnSignal(jobId, "first", ready, start) }
            val second = workers.submit<List<Int>> { claimOnSignal(jobId, "second", ready, start) }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue()
            start.countDown()

            val firstIds = first.get(5, TimeUnit.SECONDS)
            val secondIds = second.get(5, TimeUnit.SECONDS)
            assertThat(firstIds).hasSize(2).doesNotContainAnyElementsOf(secondIds)
            assertThat(secondIds).hasSize(2)
            assertThat(jdbc.queryForList("SELECT time_deposit_id FROM interest_payment_claims", Int::class.javaObjectType))
                .containsExactlyInAnyOrder(1, 2, 3, 4)
        } finally {
            workers.shutdownNow()
            check(workers.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    private fun claimOnSignal(jobId: UUID, worker: String, ready: CountDownLatch, start: CountDownLatch): List<Int> {
        ready.countDown()
        check(start.await(5, TimeUnit.SECONDS)) { "Workers were not released to claim work" }
        return depositIds(claims.claimBatch(jobId, 2, worker))
    }

    private fun assertWorkerSkipsLockedDeposit(jobId: UUID) {
        val worker = Executors.newSingleThreadExecutor()
        try {
            transactions.executeWithoutResult {
                jdbc.queryForObject("SELECT id FROM time_deposits WHERE id = 1 FOR UPDATE", Int::class.javaObjectType)
                val future = worker.submit<List<Int>> { depositIds(claims.claimBatch(jobId, 2, "other")) }
                assertThat(future.get(5, TimeUnit.SECONDS)).containsExactly(2)
            }
        } finally {
            worker.shutdownNow()
            check(worker.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    private fun activeJob(cutoff: LocalDate): InterestJob {
        val receipt = jobs.submit(cutoff)
        val job = checkNotNull(jobs.activateOrGetActive())
        assertThat(job.id).isEqualTo(receipt.operationId)
        return job
    }

    private fun claimOne(cutoff: LocalDate): DepositClaim =
        claims.claimBatch(activeJob(cutoff).id, 1, "worker").single()

    private fun assertSettled(claim: DepositClaim) {
        val result = service.processInterestBatch(listOf(claim), claim.identity.interestPeriod).single()
        assertThat(result.claim).isEqualTo(claim.identity)
        assertThat(result.outcome).isEqualTo(SettlementOutcome.SETTLED)
    }

    private fun depositIds(batch: List<DepositClaim>): List<Int> = batch.map { it.identity.depositId }

    private fun claimedPeriods(batch: List<DepositClaim>): List<Pair<Int, LocalDate>> =
        batch.map { it.identity.depositId to it.identity.interestPeriod }

    private fun deposit(
        id: Int,
        balance: String = "12000.00",
        opened: LocalDate = date("2025-01-01"),
        watermark: LocalDate? = january,
        payment: LocalDate? = january,
        version: Long = 5,
    ) {
        jdbc.update(
            """
            INSERT INTO time_deposits (
                id, plan_type, opened_date, last_interest_applied_date, balance, version, last_interest_evaluated_period
            ) VALUES (?, 'basic', ?, ?, ?, ?, ?)
            """.trimIndent(),
            id, opened, payment, BigDecimal(balance), version, watermark,
        )
    }

    private fun arrangeWithdrawalAfterSnapshot() {
        deposits.afterRead.set { postWithdrawal(1, "2000.00") }
    }

    private fun postWithdrawal(depositId: Int, amount: String) {
        val debit = BigDecimal(amount)
        val withdrawalTransaction = TransactionTemplate(transactionManager)
        withdrawalTransaction.propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        withdrawalTransaction.executeWithoutResult {
            jdbc.update("INSERT INTO withdrawals (id, time_deposit_id, amount, date) VALUES (10, ?, ?, ?)",
                depositId, debit, date("2026-03-15"))
            jdbc.update("UPDATE time_deposits SET balance = balance - ?, version = version + 1 WHERE id = ?",
                debit, depositId)
        }
    }

    private fun assertRollbackOnClaimDeletion(claim: DepositClaim) {
        jdbc.execute("CREATE SEQUENCE test_observed_credit")
        try {
            jdbc.execute(
                """
                CREATE FUNCTION reject_claim_deletion() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF (SELECT balance FROM time_deposits WHERE id = OLD.time_deposit_id) = 12010.00 THEN
                        PERFORM nextval('test_observed_credit');
                    END IF;
                    RAISE EXCEPTION 'test fault during claim deletion';
                END;
                $$
                """.trimIndent(),
            )
            try {
                jdbc.execute(
                    """
                    CREATE TRIGGER reject_claim_deletion
                    BEFORE DELETE ON interest_payment_claims
                    FOR EACH ROW EXECUTE FUNCTION reject_claim_deletion()
                    """.trimIndent(),
                )
                try {
                    val result = service.processInterestBatch(listOf(claim), february).single()
                    assertThat(result.outcome).isEqualTo(SettlementOutcome.TECHNICAL_FAILURE)
                    // PostgreSQL sequence increments remain visible after a transaction rolls back.
                    assertThat(jdbc.queryForObject("SELECT is_called FROM test_observed_credit", Boolean::class.javaObjectType))
                        .isTrue()
                    assertDeposit(1, "12000.00", january, january, 5)
                    assertThat(claimCount()).isEqualTo(1)
                } finally {
                    jdbc.execute("DROP TRIGGER reject_claim_deletion ON interest_payment_claims")
                }
            } finally {
                jdbc.execute("DROP FUNCTION reject_claim_deletion()")
            }
        } finally {
            jdbc.execute("DROP SEQUENCE test_observed_credit")
        }
    }

    private fun assertDeposit(id: Int, balance: String, payment: LocalDate?, watermark: LocalDate, version: Long) {
        val state = jdbc.queryForMap(
            """
            SELECT balance, last_interest_applied_date, last_interest_evaluated_period, version
            FROM time_deposits WHERE id = ?
            """.trimIndent(), id,
        )
        assertThat(state["balance"] as BigDecimal).isEqualByComparingTo(balance)
        assertThat((state["last_interest_applied_date"] as java.sql.Date?)?.toLocalDate()).isEqualTo(payment)
        assertThat((state["last_interest_evaluated_period"] as java.sql.Date).toLocalDate()).isEqualTo(watermark)
        assertThat((state["version"] as Number).toLong()).isEqualTo(version)
    }

    private fun constraintDefinitions(table: String): List<String> = jdbc.queryForList(
        "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid = CAST(? AS regclass)",
        String::class.java,
        table,
    )

    private fun assertForeignKey(table: String, column: String, target: String) {
        assertThat(constraintDefinitions(table)).anyMatch { it.startsWith("FOREIGN KEY ($column) REFERENCES $target") }
    }

    private fun jobDate(id: UUID, column: String): LocalDate? = jdbc.queryForObject(
        "SELECT $column FROM interest_payment_jobs WHERE id = ?", LocalDate::class.java, id,
    )

    private fun jobCount(): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM interest_payment_jobs", Int::class.javaObjectType))

    private fun claimCount(): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM interest_payment_claims", Int::class.javaObjectType))

    private fun withdrawalAmount(depositId: Int): BigDecimal? = jdbc.queryForObject(
        "SELECT amount FROM withdrawals WHERE time_deposit_id = ?", BigDecimal::class.java, depositId,
    )

    @TestConfiguration(proxyBeanMethods = false)
    class ProbeConfiguration {
        @Bean
        @Primary
        fun fixedBusinessClock(): Clock = Clock.fixed(Instant.parse("2026-05-01T10:00:00Z"), ZoneOffset.UTC)

        @Bean
        @Primary
        fun snapshotProbe(@Qualifier("postgresTimeDepositRepository") delegate: TimeDepositRepository) =
            SnapshotProbe(delegate)
    }

    class SnapshotProbe(private val delegate: TimeDepositRepository) : TimeDepositRepository by delegate {
        val afterRead = AtomicReference<(() -> Unit)?>()

        override fun loadForClaims(claims: List<DepositClaim>) =
            delegate.loadForClaims(claims).also { afterRead.getAndSet(null)?.invoke() }
    }

    companion object {
        private fun date(value: String): LocalDate = LocalDate.parse(value)
        private val january = date("2026-01-31")
        private val february = date("2026-02-28")
        private val march = date("2026-03-31")

        @Container
        @JvmField
        val postgres = PostgreSQLContainer<Nothing>("postgres:16")

        @DynamicPropertySource
        @JvmStatic
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgres::getJdbcUrl)
            registry.add("spring.datasource.username", postgres::getUsername)
            registry.add("spring.datasource.password", postgres::getPassword)
        }
    }
}
