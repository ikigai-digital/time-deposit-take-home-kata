package org.ikigaidigital.integration

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.ikigaidigital.TimeDepositApplication
import org.ikigaidigital.worker.InterestPaymentWorker
import org.ikigaidigital.repository.DepositClaimRepository
import org.ikigaidigital.repository.TimeDepositRepository
import org.ikigaidigital.service.InterestPaymentJobService
import org.ikigaidigital.service.TimeDepositService
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Timeout
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.ResponseEntity
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.containers.PostgreSQLContainer

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "interest-payment.worker.enabled=false",
        "interest-payment.worker.batch-size=2",
        "interest-payment.worker.concurrency=2",
        "interest-payment.worker.max-attempts=3",
        "spring.datasource.hikari.maximum-pool-size=6",
    ],
)
@Import(PostgresAcceptanceTest.FixedClockConfiguration::class)
@Timeout(30)
abstract class PostgresAcceptanceTest {
    @Autowired protected lateinit var jdbc: JdbcTemplate
    @Autowired protected lateinit var transactionManager: PlatformTransactionManager
    @Autowired protected lateinit var jobs: InterestPaymentJobService
    @Autowired protected lateinit var claims: DepositClaimRepository
    @Autowired protected lateinit var deposits: TimeDepositRepository
    @Autowired protected lateinit var service: TimeDepositService
    @Autowired protected lateinit var worker: InterestPaymentWorker
    @Autowired protected lateinit var clock: MutableBusinessClock
    @Autowired protected lateinit var http: TestRestTemplate
    @Autowired protected lateinit var json: ObjectMapper
    @LocalServerPort protected var port: Int = 0
    protected val jan: LocalDate = date("2026-01-31")
    protected val feb: LocalDate = date("2026-02-28")
    protected val mar: LocalDate = date("2026-03-31")
    protected val apr: LocalDate = date("2026-04-30")

    protected fun date(value: String): LocalDate = LocalDate.parse(value)

    protected fun databaseLog(): String = postgres.logs

    @BeforeEach
    fun prepareTest() {
        clock.set("2026-05-01T10:00:00Z")
        http.restTemplate.requestFactory = SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(Duration.ofSeconds(5))
            setReadTimeout(Duration.ofSeconds(5))
        }
    }

    @AfterEach
    fun clearFixtures() {
        if (jdbc.queryForObject("SELECT to_regclass('interest_payment_claims') IS NOT NULL", Boolean::class.javaObjectType) == true) {
            jdbc.execute("TRUNCATE interest_payment_claims, interest_payment_jobs, withdrawals, time_deposits")
        }
    }

    protected fun deposit(
        id: Int = 1,
        plan: String = "basic",
        balance: String = "12000.00",
        opened: LocalDate = date("2025-01-01"),
        watermark: LocalDate? = jan,
        paid: LocalDate? = watermark,
        version: Long = 5,
    ) {
        jdbc.update("""
            INSERT INTO time_deposits
                (id, plan_type, balance, opened_date, last_interest_evaluated_period, last_interest_applied_date, version)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(), id, plan, BigDecimal(balance), opened, watermark, paid, version)
    }

    protected fun withdraw(id: Int, depositId: Int, amount: String, on: LocalDate, abort: Boolean = false) {
        val debit = BigDecimal(amount)
        val tx = TransactionTemplate(transactionManager)
        tx.propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        tx.executeWithoutResult {
            jdbc.update("INSERT INTO withdrawals (id, time_deposit_id, amount, date) VALUES (?, ?, ?, ?)", id, depositId, debit, on)
            if (abort) error("test withdrawal rollback")
            check(jdbc.update("UPDATE time_deposits SET balance = balance - ?, version = version + 1 WHERE id = ?", debit, depositId) == 1)
        }
    }

    protected fun state(id: Int = 1): DepositState = checkNotNull(jdbc.queryForObject(
        """
        SELECT balance, last_interest_evaluated_period, last_interest_applied_date, version
        FROM time_deposits WHERE id = ?
        """.trimIndent(), { row, _ ->
            DepositState(row.getBigDecimal(1), row.getObject(2, LocalDate::class.java),
                row.getObject(3, LocalDate::class.java), row.getLong(4))
        }, id,
    ))

    protected fun assertState(id: Int, balance: String, period: LocalDate?, paid: LocalDate?, version: Long) {
        val state = state(id)
        assertThat(state.balance).isEqualByComparingTo(balance)
        assertThat(state.period).isEqualTo(period)
        assertThat(state.paid).isEqualTo(paid)
        assertThat(state.version).isEqualTo(version)
    }

    protected fun active(cutoff: LocalDate = feb): UUID {
        val id = jobs.submit(cutoff).operationId
        assertThat(jobs.activateOrGetActive()?.id).isEqualTo(id)
        return id
    }

    protected fun claim(id: UUID, owner: String = "first") = claims.claimBatch(id, 1, owner).single()

    protected fun jobStatus(id: UUID): String? =
        jdbc.queryForObject("SELECT status FROM interest_payment_jobs WHERE id = ?", String::class.java, id)

    protected fun jobCutoff(id: UUID): LocalDate? =
        jdbc.queryForObject("SELECT cutoff_date FROM interest_payment_jobs WHERE id = ?", LocalDate::class.java, id)

    protected fun claimStatus(depositId: Int): String? =
        jdbc.queryForObject("SELECT status FROM interest_payment_claims WHERE time_deposit_id = ?", String::class.java, depositId)

    protected fun due(depositId: Int) {
        jdbc.update("UPDATE interest_payment_claims SET next_attempt_at = CURRENT_TIMESTAMP - INTERVAL '1 second' WHERE time_deposit_id = ?", depositId)
    }

    protected fun expire(depositId: Int) {
        jdbc.update("UPDATE interest_payment_claims SET lease_until = CURRENT_TIMESTAMP - INTERVAL '1 second' WHERE time_deposit_id = ?", depositId)
    }

    protected fun jobRows(): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM interest_payment_jobs", Int::class.javaObjectType))

    protected fun claimRows(): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM interest_payment_claims", Int::class.javaObjectType))

    protected fun withdrawalRows(): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM withdrawals", Int::class.javaObjectType))

    protected fun drain(jobId: UUID, timeout: Duration = Duration.ofSeconds(15)) {
        await().atMost(timeout).until {
            if (jobStatus(jobId) in terminalStatuses) true
            else {
                worker.tick()
                jobStatus(jobId) in terminalStatuses
            }
        }
    }

    protected fun post(date: LocalDate? = null): ResponseEntity<String> =
        http.postForEntity("/time-deposits/update-balances" + (date?.let { "?date=$it" } ?: ""), null, String::class.java)

    protected fun getDeposits(): ResponseEntity<String> = http.getForEntity("/time-deposits", String::class.java)
    protected fun payload(body: String?): JsonNode = json.readTree(checkNotNull(body))
    protected fun operation(body: String?): UUID = UUID.fromString(payload(body).required("operationId").asText())

    protected fun application(vararg settings: String): ConfigurableApplicationContext =
        SpringApplicationBuilder(TimeDepositApplication::class.java, FixedClockConfiguration::class.java)
            .properties(
                "spring.datasource.url=${postgres.jdbcUrl}",
                "spring.datasource.username=${postgres.username}",
                "spring.datasource.password=${postgres.password}",
                "spring.main.web-application-type=none",
                "interest-payment.worker.enabled=false",
            )
            .run(*settings)

    protected fun <T> concurrent(
        first: () -> T,
        second: () -> T,
        timeout: Duration = Duration.ofSeconds(10),
    ): Pair<T, T> {
        val workers = Executors.newFixedThreadPool(2)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        fun task(action: () -> T) = Callable {
            ready.countDown()
            check(start.await(10, TimeUnit.SECONDS))
            action()
        }
        try {
            val left = workers.submit(task(first))
            val right = workers.submit(task(second))
            check(ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            return left.get(timeout.toMillis(), TimeUnit.MILLISECONDS) to
                right.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
        } finally {
            workers.shutdownNow()
            check(workers.awaitTermination(10, TimeUnit.SECONDS))
        }
    }

    data class DepositState(val balance: BigDecimal, val period: LocalDate?, val paid: LocalDate?, val version: Long)

    @TestConfiguration(proxyBeanMethods = false)
    class FixedClockConfiguration {
        @Bean
        @Primary
        fun mutableBusinessClock() = MutableBusinessClock()
    }

    class MutableBusinessClock(
        private val instant: AtomicReference<Instant> = AtomicReference(Instant.parse("2026-05-01T10:00:00Z")),
        private val zone: ZoneId = ZoneOffset.UTC,
    ) : Clock() {
        fun set(value: String) = instant.set(Instant.parse(value))
        override fun instant(): Instant = instant.get()
        override fun getZone(): ZoneId = zone
        override fun withZone(zone: ZoneId): Clock = MutableBusinessClock(instant, zone)
    }

    companion object {
        private val terminalStatuses = setOf("COMPLETED", "COMPLETED_WITH_FAILURES", "FAILED")
        private val postgres by lazy {
            PostgreSQLContainer<Nothing>("postgres:16").also { it.start() }
        }

        @DynamicPropertySource
        @JvmStatic
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { postgres.jdbcUrl }
            registry.add("spring.datasource.username") { postgres.username }
            registry.add("spring.datasource.password") { postgres.password }
        }
    }
}
