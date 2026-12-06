package org.ikigaidigital.integration

import java.net.Socket
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.ikigaidigital.domain.CalculatorAdapter
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.boot.test.web.client.getForEntity
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.transaction.support.TransactionTemplate

@Suppress("INVALID_CHARACTERS")
class InterestApiIT : PostgresAcceptanceTest() {
    @Test
    @JvmName("api01")
    @DisplayName("[API-01]returns an empty JSON array when there are no deposits")
    final fun `[API-01]returns an empty JSON array when there are no deposits`() {
        val response = getDeposits()
        assertThat(response.statusCode.value()).isEqualTo(200)
        assertThat(payload(response.body).isArray).isTrue()
        assertThat(payload(response.body).size()).isZero()
    }

    @Test
    @JvmName("api02")
    @DisplayName("[API-02]returns the required deposit fields and only their own withdrawals")
    final fun `[API-02]returns the required deposit fields and only their own withdrawals`() {
        deposit(1)
        deposit(2, plan = "premium", paid = null)
        withdraw(11, 1, "1000.00", date("2026-03-15"))

        assertMixedDeposits()
    }

    @Test
    @JvmName("api03")
    @DisplayName("[API-03]responds after durable submission for supplied and omitted dates while work is paused")
    final fun `[API-03]responds after durable submission for supplied and omitted dates while work is paused`() {
        deposit()
        val explicit = post(feb)
        val omitted = post()
        assertThat(explicit.statusCode.value()).isEqualTo(202)
        assertThat(omitted.statusCode.value()).isEqualTo(202)
        assertThat(jobCutoff(operation(explicit.body))).isEqualTo(feb)
        assertThat(jobCutoff(operation(omitted.body))).isEqualTo(apr)
        assertThat(payload(omitted.body).required("requestedReferenceDate").asText()).isEqualTo("2026-05-01")
        assertThat(payload(explicit.body).required("effectiveCutoffDate").asText()).isEqualTo("2026-02-28")
        assertThat(payload(explicit.body).required("status").asText()).isIn("ACCEPTED", "PENDING")
        assertThat(jobRows()).isEqualTo(2)
        assertThat(claimRows()).isZero()
        assertState(1, "12000.00", jan, jan, 5)
        verifyNoInteractions(calculator)
    }

    @Test
    @JvmName("api04")
    @DisplayName("[API-04]rejects malformed and future dates without creating a job")
    final fun `[API-04]rejects malformed and future dates without creating a job`() {
        val malformed = http.postForEntity("/time-deposits/update-balances?date=not-a-date", null, String::class.java)
        val future = post(date("2026-05-02"))

        assertThat(malformed.statusCode.value()).isEqualTo(400)
        assertThat(future.statusCode.value()).isEqualTo(400)
        assertThat(jobRows()).isZero()
    }

    @Test
    @JvmName("api05")
    @DisplayName("[API-05]returns a server error if durable enqueue rolls back")
    final fun `[API-05]returns a server error if durable enqueue rolls back`() {
        assertEnqueueFailure()
    }

    @Test
    @JvmName("api06")
    @DisplayName("[API-06]gives concurrent duplicate submissions one durable operation ID")
    final fun `[API-06]gives concurrent duplicate submissions one durable operation ID`() {
        assertConcurrentSubmissions()
    }

    @Test
    @JvmName("api07")
    @DisplayName("[API-07]returns the existing job when the caller discards the acceptance response")
    final fun `[API-07]returns the existing job when the caller discards the acceptance response`() {
        deposit()
        val lost = submitWithoutReadingResponse()
        val retry = post(feb)
        assertThat(retry.statusCode.value()).isEqualTo(202)
        assertThat(operation(retry.body)).isEqualTo(lost)
        assertThat(jobRows()).isEqualTo(1)

        drain(lost)

        assertState(1, "12010.00", feb, feb, 6)
    }

    @Test
    @JvmName("api08")
    @DisplayName("[API-08]settles an accepted job when real polling starts again")
    final fun `[API-08]settles an accepted job when real polling starts again`() {
        deposit()
        val response = post(feb)
        assertThat(response.statusCode.value()).isEqualTo(202)
        val job = operation(response.body)
        assertState(1, "12000.00", jan, jan, 5)

        assertRealPollingCompletes(job)

        assertState(1, "12010.00", feb, feb, 6)
        assertThat(claimRows()).isZero()
    }

    @Test
    @JvmName("api09")
    @DisplayName("[API-09]exposes committed partial progress and hides an uncommitted financial update")
    final fun `[API-09]exposes committed partial progress and hides an uncommitted financial update`() {
        deposit(1)
        deposit(2)
        val job = active(feb)
        val claim = claim(job)
        service.processInterestBatch(listOf(claim), feb)

        assertCommittedReadDuringWrite(claim.identity.depositId)
    }

    @Test
    @JvmName("api10")
    @DisplayName("[API-10]completes an accepted job with no eligible deposits and no financial writes")
    final fun `[API-10]completes an accepted job with no eligible deposits and no financial writes`() {
        deposit(opened = date("2026-03-01"), watermark = null, version = 0)
        val response = post(feb)
        assertThat(response.statusCode.value()).isEqualTo(202)
        val job = operation(response.body)

        drain(job)

        assertThat(jobStatus(job)).isEqualTo("COMPLETED")
        assertState(1, "12000.00", null, null, 0)
        assertThat(claimRows()).isZero()
    }

    @Test
    @JvmName("api11")
    @DisplayName("[API-11]documents exactly two business operations with an optional date and async acceptance")
    final fun `[API-11]documents exactly two business operations with an optional date and async acceptance`() {
        assertOpenApiContract()
    }

    @Test
    @JvmName("api12")
    @DisplayName("[API-12]queues a distinct cutoff behind the active job and completes an older cutoff without new credits")
    final fun `[API-12]queues a distinct cutoff behind the active job and completes an older cutoff without new credits`() {
        deposit()
        val first = post(apr)
        assertThat(first.statusCode.value()).isEqualTo(202)
        val firstId = operation(first.body)
        assertThat(jobs.activateOrGetActive()?.id).isEqualTo(firstId)
        val second = post(feb)
        assertThat(second.statusCode.value()).isEqualTo(202)
        val secondId = operation(second.body)
        assertThat(secondId).isNotEqualTo(firstId)
        assertThat(jobStatus(secondId)).isEqualTo("PENDING")
        assertThat(jobs.activateOrGetActive()?.id).isEqualTo(firstId)

        drain(firstId)
        drain(secondId)

        assertState(1, "12030.03", apr, apr, 8)
        assertThat(jobStatus(secondId)).isEqualTo("COMPLETED")
    }

    @MockitoSpyBean private lateinit var calculator: CalculatorAdapter

    private fun assertMixedDeposits() {
        val response = getDeposits()
        assertThat(response.statusCode.value()).isEqualTo(200)
        val deposits = payload(response.body).associateBy { it.required("id").asInt() }
        assertThat(deposits.keys).containsExactlyInAnyOrder(1, 2)
        val basic = deposits.getValue(1)
        assertThat(basic.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(
            "id", "planType", "balance", "openedDate", "lastInterestAppliedDate", "withdrawals",
        )
        assertThat(basic.required("planType").asText()).isEqualTo("basic")
        assertThat(basic.required("balance").decimalValue()).isEqualByComparingTo("11000.00")
        assertThat(basic.required("openedDate").asText()).isEqualTo("2025-01-01")
        assertThat(basic.required("lastInterestAppliedDate").asText()).isEqualTo("2026-01-31")
        val withdrawal = basic.required("withdrawals").single()
        assertThat(withdrawal.required("id").asInt()).isEqualTo(11)
        assertThat(withdrawal.required("amount").decimalValue()).isEqualByComparingTo("1000.00")
        assertThat(withdrawal.required("date").asText()).isEqualTo("2026-03-15")
        assertThat(deposits.getValue(2).required("withdrawals").size()).isZero()
        assertThat(deposits.getValue(2).required("lastInterestAppliedDate").isNull).isTrue()
    }

    private fun assertEnqueueFailure() {
        jdbc.execute("""
            CREATE FUNCTION reject_test_enqueue() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
                RAISE EXCEPTION 'test enqueue failure';
            END;
            $$
        """.trimIndent())
        try {
            jdbc.execute("""
                CREATE TRIGGER reject_test_enqueue AFTER INSERT ON interest_payment_jobs
                FOR EACH ROW EXECUTE FUNCTION reject_test_enqueue()
                """.trimIndent())
            try {
                assertThat(post(feb).statusCode.is5xxServerError).isTrue()
                assertThat(jobRows()).isZero()
                assertThat(claimRows()).isZero()
            } finally {
                jdbc.execute("DROP TRIGGER reject_test_enqueue ON interest_payment_jobs")
            }
        } finally {
            jdbc.execute("DROP FUNCTION reject_test_enqueue()")
        }
    }

    private fun assertConcurrentSubmissions() {
        val (left, right) = concurrent({ post(feb) }, { post(date("2026-03-03")) })
        assertThat(left.statusCode.value()).isEqualTo(202)
        assertThat(right.statusCode.value()).isEqualTo(202)
        assertThat(operation(left.body)).isEqualTo(operation(right.body))
        assertThat(jobRows()).isEqualTo(1)
        assertThat(claimRows()).isZero()
    }

    private fun submitWithoutReadingResponse(): UUID {
        Socket("127.0.0.1", port).use { socket ->
            val request = "POST /time-deposits/update-balances?date=$feb HTTP/1.1\r\n" +
                "Host: localhost\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().write(request.toByteArray(StandardCharsets.US_ASCII))
            socket.getOutputStream().flush()
            await().atMost(Duration.ofSeconds(10)).until { jobRows() == 1 }
        }
        return checkNotNull(jdbc.queryForObject("SELECT id FROM interest_payment_jobs", UUID::class.java))
    }

    private fun assertRealPollingCompletes(job: UUID) {
        application("--interest-payment.worker.enabled=true", "--interest-payment.worker.polling-interval=20ms").use {
            await().atMost(Duration.ofSeconds(15)).until { jobStatus(job) == "COMPLETED" }
        }
    }

    private fun assertCommittedReadDuringWrite(settledId: Int) {
        val pendingId = if (settledId == 1) 2 else 1
        TransactionTemplate(transactionManager).executeWithoutResult { tx ->
            jdbc.update("UPDATE time_deposits SET balance = 99999.00, version = version + 1 WHERE id = ?", pendingId)
            val response = getDeposits()
            assertThat(response.statusCode.value()).isEqualTo(200)
            val balances = payload(response.body).associate { it.required("id").asInt() to it.required("balance").decimalValue() }
            assertThat(balances[settledId]).isEqualByComparingTo("12010.00")
            assertThat(balances[pendingId]).isEqualByComparingTo("12000.00")
            tx.setRollbackOnly()
        }
        assertState(pendingId, "12000.00", jan, jan, 5)
    }

    private fun assertOpenApiContract() {
        val response = http.getForEntity<String>("/v3/api-docs")
        assertThat(response.statusCode.value()).isEqualTo(200)
        val paths = payload(response.body).required("paths")
        val operations = paths.properties().asSequence()
            .filterNot { it.key.startsWith("/actuator") || it.key == "/health" }
            .flatMap { path ->
                path.value.fieldNames().asSequence().filter { it in httpMethods }.map { "$it ${path.key}" }
            }.toList()
        assertThat(operations).containsExactlyInAnyOrder("get /time-deposits", "post /time-deposits/update-balances")
        val submit = paths.required("/time-deposits/update-balances").required("post")
        val date = submit.required("parameters").single { it.required("name").asText() == "date" }
        assertThat(date.required("in").asText()).isEqualTo("query")
        assertThat(date.path("required").asBoolean(false)).isFalse()
        assertThat(date.required("schema").required("format").asText()).isEqualTo("date")
        assertThat(submit.required("responses").has("202")).isTrue()
    }

    private val httpMethods = setOf("get", "post", "put", "patch", "delete", "head", "options", "trace")
}
