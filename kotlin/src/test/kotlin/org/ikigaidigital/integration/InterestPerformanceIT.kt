package org.ikigaidigital.integration

import com.zaxxer.hikari.HikariDataSource
import java.lang.management.ManagementFactory
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.sql.DataSource
import org.assertj.core.api.Assertions.assertThat
import org.ikigaidigital.repository.DepositClaimRepository
import org.ikigaidigital.repository.TimeDepositRepository
import org.ikigaidigital.service.TimeDepositService
import org.ikigaidigital.domain.ProcessingResult
import org.ikigaidigital.domain.SettlementOutcome
import org.ikigaidigital.domain.ClaimIdentity
import org.ikigaidigital.domain.DepositClaim
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyList
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.boot.web.client.RestTemplateBuilder
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean

@EnabledIfSystemProperty(named = "kata.performance", matches = "true")
@Timeout(value = 3, unit = TimeUnit.MINUTES)
@Suppress("INVALID_CHARACTERS")
class InterestPerformanceIT : PostgresAcceptanceTest() {
    @Test
    @JvmName("ops04")
    @DisplayName("[OPS-04]inspects the actual discovery plan with a selective watermark distribution")
    final fun `[OPS-04]inspects the actual discovery plan with a selective watermark distribution`() {
        seedDeposits(20_000, 4)
        jdbc.execute("ANALYZE time_deposits")
        val job = active()

        assertClaimIndexPlan(job)
    }

    @Test
    @JvmName("ops05")
    @DisplayName("[OPS-05]measures actual snapshot queries and the deposit date index on large histories")
    final fun `[OPS-05]measures actual snapshot queries and the deposit date index on large histories`() {
        seedDeposits(400, 400)
        seedWithdrawals(400, 100)
        jdbc.execute("ANALYZE withdrawals")
        val job = active()
        val batch = claims.claimBatch(job, 2, "query-plan")

        assertWithdrawalIndexPlan(batch)
    }

    @Test
    @JvmName("ops06")
    @DisplayName("[OPS-06]measures a catch up backlog with concurrent withdrawals and verifies no gaps or duplicate credits")
    final fun `[OPS-06]measures a catch up backlog with concurrent withdrawals and verifies no gaps or duplicate credits`() {
        seedDeposits(300, 300)
        val job = active(apr)

        measureCatchUpWithWithdrawals(job)
    }

    @Test
    @JvmName("ops07")
    @DisplayName("[OPS-07]measures enqueue latency as deposit count grows separately from settlement")
    final fun `[OPS-07]measures enqueue latency as deposit count grows separately from settlement`() {
        measureEnqueueAtSizes(listOf(100, 10_000))
    }

    @MockitoSpyBean private lateinit var financialService: TimeDepositService
    @Autowired private lateinit var source: DataSource

    private fun seedDeposits(total: Int, pending: Int) {
        jdbc.update("""
            INSERT INTO time_deposits
                (id, plan_type, balance, opened_date, last_interest_evaluated_period, last_interest_applied_date, version)
            SELECT n, 'basic', 12000.00, DATE '2025-01-01',
                CASE WHEN n <= ? THEN DATE '2026-01-31' ELSE DATE '2026-02-28' END, DATE '2026-01-31', 5
            FROM generate_series(1, ?) AS n
            """.trimIndent(), pending, total)
    }

    private fun seedWithdrawals(deposits: Int, movements: Int) {
        org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult {
            jdbc.update("""
                INSERT INTO withdrawals (id, time_deposit_id, amount, date)
                SELECT (d - 1) * ? + n, d, 1.00, DATE '2026-03-01' + (n % 60)
                FROM generate_series(1, ?) AS d CROSS JOIN generate_series(1, ?) AS n
                """.trimIndent(), movements, deposits, movements)
            jdbc.update("UPDATE time_deposits SET balance = balance - ?, version = version + 1", movements)
        }
    }

    private fun assertClaimIndexPlan(job: java.util.UUID) {
        val logStart = databaseLog().length
        explainApplication().use { context ->
            val batch = context.getBean(DepositClaimRepository::class.java).claimBatch(job, 2, "plan-check")
            assertThat(batch.map { it.identity.depositId }).hasSize(2).allMatch { it in 1..4 }
        }
        val plan = databaseLog().drop(logStart)
        assertThat(plan).contains("idx_deposits_evaluation", "Actual Rows", "Shared Hit Blocks")
        println("OPS-04 actual discovery plan:\n$plan")
    }

    private fun assertWithdrawalIndexPlan(batch: List<DepositClaim>) {
        assertThat(batch).hasSize(2)
        val logStart = databaseLog().length
        explainApplication().use { context ->
            val snapshots = context.getBean(TimeDepositRepository::class.java).loadForClaims(batch)
            assertThat(snapshots).hasSize(2).allMatch { it.withdrawals.size == 100 }
        }
        val plan = databaseLog().drop(logStart)
        val lookupCount = plan.split("\"Query Text\":").drop(1).count { statement ->
            Regex("(?i)\\bwithdrawals\\b").containsMatchIn(statement.substringBefore("\"Plan\":"))
        }
        assertThat(lookupCount).isEqualTo(1)
        assertThat(plan).contains("idx_withdrawals_deposit_date", "Actual Rows", "Shared Hit Blocks")
        println("OPS-05 withdrawal lookups=$lookupCount\n$plan")
    }

    private fun measureCatchUpWithWithdrawals(job: java.util.UUID) {
        val staleVersions = AtomicInteger()
        val expiredClaims = AtomicInteger()
        val peakConnections = AtomicInteger()
        val peakHeap = AtomicLong()
        val pool = source.unwrap(HikariDataSource::class.java)
        doAnswer { invocation ->
            peakConnections.accumulateAndGet(pool.hikariPoolMXBean.activeConnections) { peak, current -> maxOf(peak, current) }
            peakHeap.accumulateAndGet(ManagementFactory.getMemoryMXBean().heapMemoryUsage.used) { peak, current -> maxOf(peak, current) }
            expiredClaims.addAndGet(invocation.getArgument<List<DepositClaim>>(0).count { it.leaseUntil.isBefore(Instant.now()) })
            @Suppress("UNCHECKED_CAST")
            val outcomes = invocation.callRealMethod() as List<ProcessingResult>
            staleVersions.addAndGet(outcomes.count { it.outcome == SettlementOutcome.STALE_VERSION })
            outcomes
        }.`when`(financialService).processInterestBatch(
            anyList(), any(LocalDate::class.java) ?: apr, any<(ClaimIdentity) -> Boolean>() ?: { true },
        )

        val start = System.nanoTime()
        concurrent(
            { drain(job, Duration.ofMinutes(2)) },
            { for (id in 1..80) withdraw(id, id, "500.00", date("2026-05-01")) },
            timeout = Duration.ofMinutes(2),
        )
        val elapsed = Duration.ofNanos(System.nanoTime() - start)
        val badStates = jdbc.queryForObject("""
            SELECT count(*) FROM time_deposits
            WHERE last_interest_evaluated_period IS DISTINCT FROM DATE '2026-04-30'
               OR last_interest_applied_date IS DISTINCT FROM DATE '2026-04-30'
               OR version <> CASE WHEN id <= 80 THEN 9 ELSE 8 END
               OR balance <> CASE WHEN id <= 80 THEN 11530.03 ELSE 12030.03 END
            """.trimIndent(), Int::class.javaObjectType)
        assertThat(badStates).isZero()
        assertThat(withdrawalRows()).isEqualTo(80)
        assertThat(claimRows()).isZero()
        assertThat(jobStatus(job)).isEqualTo("COMPLETED")
        println("OPS-06 depositsPerSecond=${300.0 / (elapsed.toNanos() / 1e9)} conflicts=${staleVersions.get()} " +
            "expiredLeasesObserved=${expiredClaims.get()} peakActiveConnections=${peakConnections.get()} peakHeapBytes=${peakHeap.get()}")
    }

    private fun measureEnqueueAtSizes(sizes: List<Int>) {
        explainApplication("--spring.main.web-application-type=servlet", "--server.port=0").use { context ->
            val port = (context as ServletWebServerApplicationContext).webServer.port
            val client = TestRestTemplate(RestTemplateBuilder()
                .rootUri("http://127.0.0.1:$port")
                .connectTimeout(Duration.ofSeconds(5))
                .readTimeout(Duration.ofSeconds(10)))
            for (size in sizes) {
                clearFixtures()
                seedDeposits(size, size)
                jdbc.execute("ANALYZE time_deposits")
                val startLog = databaseLog().length
                val startTime = System.nanoTime()
                val response = client.postForEntity("/time-deposits/update-balances?date=$feb", null, String::class.java)
                val elapsed = Duration.ofNanos(System.nanoTime() - startTime)
                assertThat(response.statusCode.value()).isEqualTo(202)
                val log = databaseLog().drop(startLog)
                assertThat(log).contains("interest_payment_jobs")
                assertThat(log).doesNotContain("interest_payment_tasks")
                assertNoDepositDiscovery(log)
                assertThat(jobRows()).isEqualTo(1)
                assertThat(claimRows()).isZero()
                assertThat(jobStatus(operation(response.body))).isEqualTo("PENDING")
                assertState(size, "12000.00", jan, jan, 5)
                println("OPS-07 deposits=$size acceptanceMillis=${elapsed.toNanos() / 1e6}")
            }
        }
    }

    private fun assertNoDepositDiscovery(log: String) {
        val queryText = Regex(""""Query Text"\s*:\s*("(?:[^"\\]|\\.)*")""")
        val statements = queryText.findAll(log).map { match ->
            json.readTree(match.groupValues[1]).asText().lowercase()
                .replace("\"", "").replace(Regex("""\s+"""), " ").trim()
        }.toList()
        assertThat(statements).anyMatch { it.contains("interest_payment_jobs") }

        val id = """(?:\w+\.)?id"""
        val deposits = """(?:\w+\.)?time_deposits(?: (?:as )?(?!where\b|join\b|order\b|limit\b)\w+)?"""
        val maxId = Regex("""select max\s*\(\s*$id\s*\) from $deposits(?=\s*[);]|$)""")
        val lastId = Regex("""select $id from $deposits order by $id desc limit 1(?=\s*[);]|$)""")
        val depositTable = Regex("""\btime_deposits\b""")
        // Submission may capture the scope boundary. Any other deposit access belongs to processing.
        assertThat(statements).noneMatch { statement ->
            depositTable.containsMatchIn(lastId.replace(maxId.replace(statement, ""), ""))
        }
    }

    private fun explainApplication(vararg settings: String) = application(
        "--spring.datasource.hikari.connection-init-sql=LOAD 'auto_explain'; " +
            "SET auto_explain.log_min_duration = '0ms'; SET auto_explain.log_analyze = on; " +
            "SET auto_explain.log_buffers = on; SET auto_explain.log_format = json",
        *settings,
    )
}
