package org.ikigaidigital.repository.postgres

import io.micrometer.core.instrument.MeterRegistry
import org.ikigaidigital.domain.InterestJob
import org.ikigaidigital.domain.JobReceipt
import org.ikigaidigital.domain.JobRequest
import org.ikigaidigital.domain.JobStatus
import org.ikigaidigital.repository.DepositClaimRepository
import org.ikigaidigital.repository.InterestJobRepository
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

private const val LOG_ICON = "📋"

// Shared acquisitions exclude terminal transitions without serializing workers against each other.
internal const val JOB_COORDINATOR_LOCK = 117348401
internal const val IN_SCOPE_UNRESOLVED = """
    COALESCE(d.last_interest_evaluated_period, DATE '-infinity') < j.cutoff_date
        AND d.opened_date <= j.cutoff_date AND d.id <= j.scope_max_deposit_id
"""

@Repository
class PostgresInterestJobRepository(
    private val jdbc: NamedParameterJdbcTemplate,
    private val claims: DepositClaimRepository,
    private val metrics: MeterRegistry,
) : InterestJobRepository {
    private val log = LoggerFactory.getLogger(javaClass)

    private val jobRow = RowMapper { row, _ ->
        InterestJob(
            row.getObject("id", UUID::class.java),
            row.getObject("requested_reference_date", LocalDate::class.java),
            row.getObject("cutoff_date", LocalDate::class.java),
            JobStatus.valueOf(row.getString("status")),
            row.getObject("created_at", OffsetDateTime::class.java).toInstant(),
            row.getObject("completed_at", OffsetDateTime::class.java)?.toInstant(),
            row.getObject("scope_max_deposit_id", Int::class.javaObjectType),
        )
    }

    override fun insertOrGet(request: JobRequest): JobReceipt {
        val cutoff = request.effectiveCutoffDate
        val inserted = jdbc.query(
            """
            WITH inserted AS (
                INSERT INTO interest_payment_jobs
                    (id, requested_reference_date, cutoff_date, status, scope_max_deposit_id)
                VALUES (:id, :requested, CAST(:cutoff AS date), 'PENDING',
                    (SELECT id FROM time_deposits ORDER BY id DESC LIMIT 1))
                ON CONFLICT (cutoff_date) DO NOTHING
                RETURNING *
            )
            SELECT * FROM inserted
            """.trimIndent(),
            mapOf("id" to UUID.randomUUID(), "requested" to request.requestedReferenceDate, "cutoff" to cutoff),
            jobRow,
        ).singleOrNull()

        // The separate read observes the competing commit at READ COMMITTED after ON CONFLICT waits.
        val job = inserted ?: if (cutoff == null) {
            jdbc.query("SELECT * FROM interest_payment_jobs WHERE cutoff_date IS NULL", jobRow).single()
        } else {
            jdbc.query("SELECT * FROM interest_payment_jobs WHERE cutoff_date = :cutoff", mapOf("cutoff" to cutoff), jobRow)
                .single()
        }
        return JobReceipt(job.id, job.requestedReferenceDate, job.cutoffDate, job.status)
    }

    override fun activateOrGetActive(): InterestJob? {
        lockCoordinator()

        return jdbc.query("SELECT * FROM interest_payment_jobs WHERE status = 'PROCESSING'", jobRow).singleOrNull()
            ?: jdbc.query(
                """
                WITH candidate AS (
                    SELECT id FROM interest_payment_jobs WHERE status = 'PENDING'
                    ORDER BY created_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                ), activated AS (
                    UPDATE interest_payment_jobs j SET status = 'PROCESSING'
                    FROM candidate c WHERE j.id = c.id
                    RETURNING j.*
                )
                SELECT * FROM activated
                """.trimIndent(),
                jobRow,
            ).singleOrNull()
    }

    override fun requestRecovery(jobId: UUID): Boolean {
        lockCoordinator()

        val reopened = jdbc.update(
            """
            UPDATE interest_payment_jobs j
            SET status = 'PROCESSING', completed_at = NULL
            WHERE j.id = :id AND j.status = 'COMPLETED_WITH_FAILURES'
                AND NOT EXISTS (SELECT 1 FROM interest_payment_jobs WHERE status = 'PROCESSING')
                AND EXISTS (SELECT 1 FROM interest_payment_claims WHERE job_id = j.id AND status = 'FAILED')
            """.trimIndent(),
            mapOf("id" to jobId),
        )
        if (reopened == 0) return false

        val reset = claims.resetFailedClaims(jobId)
        check(reset > 0) { "A reopened job must have failed claims to recover" }

        log.info("$LOG_ICON interest_job_reopened jobId={} claims={}", jobId, reset)
        return true
    }

    override fun tryFinalize(jobId: UUID) {
        lockCoordinator()

        val finalized = jdbc.query(
            """
            WITH finalized AS (
                UPDATE interest_payment_jobs j
                SET status = CASE WHEN EXISTS (
                        SELECT 1 FROM time_deposits d WHERE $IN_SCOPE_UNRESOLVED
                    ) THEN 'COMPLETED_WITH_FAILURES' ELSE 'COMPLETED' END,
                    completed_at = clock_timestamp()
                WHERE j.id = :id AND j.status = 'PROCESSING'
                    AND NOT EXISTS (
                        SELECT 1 FROM interest_payment_claims c
                        WHERE c.job_id = j.id AND c.status IN ('CLAIMED', 'RETRY_PENDING')
                    )
                    AND NOT EXISTS (
                        SELECT 1 FROM time_deposits d WHERE $IN_SCOPE_UNRESOLVED
                        AND NOT EXISTS (
                            SELECT 1 FROM interest_payment_claims c
                            WHERE c.time_deposit_id = d.id AND c.status = 'FAILED'
                        )
                    )
                RETURNING status, created_at, completed_at
            )
            SELECT status, created_at, completed_at FROM finalized
            """.trimIndent(),
            mapOf("id" to jobId),
        ) { row, _ ->
            val createdAt = row.getObject("created_at", OffsetDateTime::class.java).toInstant()
            val completedAt = row.getObject("completed_at", OffsetDateTime::class.java).toInstant()
            row.getString("status") to Duration.between(createdAt, completedAt)
        }.singleOrNull() ?: return

        val (status, duration) = finalized
        log.info("$LOG_ICON interest_job_finalized jobId={} status={}", jobId, status)
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() {
                metrics.timer("interest.payment.job.duration", "status", status).record(duration)
            }
        })
    }

    internal fun countByStatus(status: JobStatus): Long = checkNotNull(jdbc.queryForObject(
        "SELECT count(*) FROM interest_payment_jobs WHERE status = :status",
        mapOf("status" to status.name), Long::class.javaObjectType,
    ))

    private fun lockCoordinator() {
        jdbc.queryForObject(
            "SELECT 1 FROM pg_advisory_xact_lock(:lock)",
            mapOf("lock" to JOB_COORDINATOR_LOCK), Int::class.javaObjectType,
        )
    }
}
