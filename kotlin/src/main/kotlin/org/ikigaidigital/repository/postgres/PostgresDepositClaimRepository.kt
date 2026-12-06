package org.ikigaidigital.repository.postgres

import org.ikigaidigital.configuration.WorkerProperties
import org.ikigaidigital.domain.ClaimIdentity
import org.ikigaidigital.domain.ClaimStatus
import org.ikigaidigital.domain.DepositClaim
import org.ikigaidigital.domain.RetryDetails
import org.ikigaidigital.repository.DepositClaimRepository
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@Repository
class PostgresDepositClaimRepository(
    private val jdbc: NamedParameterJdbcTemplate,
    private val worker: WorkerProperties,
) : DepositClaimRepository {
    private val nextPath = AtomicInteger()

    private val claimRow = RowMapper { row, _ ->
        DepositClaim(
            ClaimIdentity(
                row.getInt("time_deposit_id"),
                row.getObject("job_id", UUID::class.java),
                row.getObject("interest_period", LocalDate::class.java),
                row.getString("claimed_by"),
                row.getObject("claim_token", UUID::class.java),
            ),
            row.getObject("lease_until", OffsetDateTime::class.java).toInstant(),
            row.getInt("attempts"),
            row.getObject("next_attempt_at", OffsetDateTime::class.java)?.toInstant(),
            ClaimStatus.valueOf(row.getString("status")),
        )
    }

    @Transactional
    override fun claimBatch(jobId: UUID, limit: Int, workerId: String): List<DepositClaim> {
        require(limit > 0) { "limit must be positive" }
        jdbc.queryForObject(
            "SELECT 1 FROM pg_advisory_xact_lock_shared(:lock)",
            mapOf("lock" to JOB_COORDINATOR_LOCK), Int::class.javaObjectType,
        )

        val paths = Acquisition.entries
        val first = nextPath.getAndUpdate { (it + 1) % paths.size }
        val parameters = mapOf(
            "job" to jobId,
            "worker" to workerId,
            "leaseMs" to worker.leaseDuration.toMillis(),
            "maxAttempts" to worker.maxAttempts,
        )
        val batch = mutableListOf<DepositClaim>()

        for (offset in paths.indices) {
            val remaining = limit - batch.size
            if (remaining == 0) break

            val sql = when (paths[(first + offset) % paths.size]) {
                Acquisition.FRESH -> DISCOVER
                Acquisition.RETRY -> RECLAIM_DUE
                Acquisition.EXPIRED -> RECLAIM_EXPIRED
            }
            batch += jdbc.query(sql, parameters + ("limit" to remaining), claimRow)
        }

        return batch
    }

    @Transactional
    override fun renew(claim: ClaimIdentity): Boolean =
        jdbc.update(
            """
            $LOCK_OWNED
            UPDATE interest_payment_claims c
            SET lease_until = clock_timestamp() + :leaseMs * INTERVAL '1 millisecond'
            FROM owned WHERE $LIVE_LEASE
            """.trimIndent(),
            claim.parameters() + ("leaseMs" to worker.leaseDuration.toMillis()),
        ) == 1

    @Transactional
    override fun renewActive(tokens: Set<UUID>): Set<UUID> {
        if (tokens.isEmpty()) return emptySet()

        return jdbc.queryForList(
            """
            WITH renewable AS MATERIALIZED (
                SELECT claim_token, lease_until FROM interest_payment_claims
                WHERE claim_token IN (:tokens) AND status = 'CLAIMED' AND lease_until > clock_timestamp()
                FOR UPDATE SKIP LOCKED
            ), renewed AS (
                UPDATE interest_payment_claims c
                SET lease_until = clock_timestamp() + :leaseMs * INTERVAL '1 millisecond'
                FROM renewable r
                WHERE c.claim_token = r.claim_token AND r.lease_until > clock_timestamp()
                RETURNING c.claim_token
            )
            SELECT claim_token FROM renewed
            UNION ALL
            SELECT c.claim_token FROM interest_payment_claims c
            WHERE c.claim_token IN (:tokens) AND c.status = 'CLAIMED' AND c.lease_until > clock_timestamp()
                AND NOT EXISTS (SELECT 1 FROM renewable r WHERE r.claim_token = c.claim_token)
            """.trimIndent(),
            mapOf("tokens" to tokens, "leaseMs" to worker.leaseDuration.toMillis()),
            UUID::class.java,
        ).toSet()
    }

    override fun lockAndValidate(claim: ClaimIdentity): Boolean = checkNotNull(jdbc.queryForObject(
        "$LOCK_OWNED SELECT EXISTS (SELECT 1 FROM owned WHERE lease_until > clock_timestamp())",
        claim.parameters(), Boolean::class.javaObjectType,
    ))

    @Transactional
    override fun release(claim: ClaimIdentity): Boolean =
        jdbc.update(
            "$LOCK_OWNED DELETE FROM interest_payment_claims c USING owned WHERE $LIVE_LEASE",
            claim.parameters(),
        ) == 1

    @Transactional
    override fun scheduleRetry(claim: ClaimIdentity, retry: RetryDetails): Boolean =
        jdbc.update(
            """
            $LOCK_OWNED
            UPDATE interest_payment_claims c
            SET status = 'RETRY_PENDING',
                next_attempt_at = clock_timestamp() + :delayMs * INTERVAL '1 millisecond',
                last_error = :reason
            FROM owned WHERE $LIVE_LEASE AND c.attempts = :attempts
            """.trimIndent(),
            claim.parameters() + mapOf(
                "attempts" to retry.attempts, "delayMs" to retry.delayMillis, "reason" to retry.reason,
            ),
        ) == 1

    @Transactional
    override fun markFailed(claim: ClaimIdentity, reason: String): Boolean =
        jdbc.update(
            """
            $LOCK_OWNED
            UPDATE interest_payment_claims c SET status = 'FAILED', next_attempt_at = NULL, last_error = :reason
            FROM owned WHERE $LIVE_LEASE
            """.trimIndent(),
            claim.parameters() + ("reason" to reason),
        ) == 1

    @Transactional
    override fun resetFailedClaims(jobId: UUID): Int =
        jdbc.update(
            """
            UPDATE interest_payment_claims
            SET status = 'RETRY_PENDING', next_attempt_at = clock_timestamp(),
                previous_attempts = previous_attempts + attempts, attempts = 0
            WHERE job_id = :job AND status = 'FAILED'
            """.trimIndent(),
            mapOf("job" to jobId),
        )

    internal fun countByStatus(status: ClaimStatus): Long = checkNotNull(jdbc.queryForObject(
        "SELECT count(*) FROM interest_payment_claims WHERE status = :status",
        mapOf("status" to status.name), Long::class.javaObjectType,
    ))

    internal fun countExpired(): Long = checkNotNull(jdbc.queryForObject(
        """
        SELECT count(*) FROM interest_payment_claims
        WHERE status = 'CLAIMED' AND lease_until <= statement_timestamp()
        """.trimIndent(),
        emptyMap<String, Any>(), Long::class.javaObjectType,
    ))

    private fun ClaimIdentity.parameters() = mapOf(
        "deposit" to depositId, "job" to jobId, "period" to interestPeriod, "worker" to workerId, "token" to token,
    )

    private enum class Acquisition { FRESH, RETRY, EXPIRED }
}

private const val LOCK_OWNED = """
    WITH owned AS MATERIALIZED (
        SELECT time_deposit_id, lease_until FROM interest_payment_claims
        WHERE time_deposit_id = :deposit AND job_id = :job
            AND interest_period = :period AND claimed_by = :worker
            AND claim_token = :token AND status = 'CLAIMED'
        FOR UPDATE
    )
"""
private const val LIVE_LEASE = "c.time_deposit_id = owned.time_deposit_id AND owned.lease_until > clock_timestamp()"
private const val NEXT_PERIOD = """
    CAST(date_trunc('month', COALESCE(d.last_interest_evaluated_period + INTERVAL '1 month', d.opened_date))
        + INTERVAL '1 month' - INTERVAL '1 day' AS date)
"""
private const val RECLAIM_CANDIDATES = """
    WITH candidates AS MATERIALIZED (
        SELECT c.time_deposit_id, c.attempts,
            d.last_interest_evaluated_period >= c.interest_period AS resolved,
            (d.id <= j.scope_max_deposit_id AND c.interest_period <= j.cutoff_date
                AND $NEXT_PERIOD = c.interest_period) IS TRUE AS current_period
        FROM interest_payment_claims c
        JOIN interest_payment_jobs j ON j.id = c.job_id
        JOIN time_deposits d ON d.id = c.time_deposit_id
        WHERE c.job_id = :job AND j.status = 'PROCESSING'
"""
private const val ADVANCE_CLAIMS = """
        LIMIT :limit FOR UPDATE OF c SKIP LOCKED
    ), discarded AS (
        DELETE FROM interest_payment_claims c USING candidates r
        WHERE c.time_deposit_id = r.time_deposit_id AND r.resolved IS TRUE
    ), exhausted AS (
        UPDATE interest_payment_claims c
        SET status = 'FAILED', next_attempt_at = NULL,
            last_error = CASE WHEN r.current_period THEN 'attempt_budget_exhausted'
                ELSE 'claim_period_mismatch' END
        FROM candidates r WHERE c.time_deposit_id = r.time_deposit_id AND r.resolved IS NOT TRUE
            AND (r.attempts >= :maxAttempts OR NOT r.current_period)
    ), reclaimed AS (
        UPDATE interest_payment_claims c
        SET status = 'CLAIMED', claim_token = gen_random_uuid(), claimed_by = :worker,
            lease_until = clock_timestamp() + :leaseMs * INTERVAL '1 millisecond',
            attempts = c.attempts + 1, next_attempt_at = NULL
        FROM candidates r WHERE c.time_deposit_id = r.time_deposit_id AND r.resolved IS NOT TRUE
            AND r.attempts < :maxAttempts AND r.current_period
        RETURNING c.*
    )
    SELECT * FROM reclaimed
"""

private const val DISCOVER = """
WITH candidates AS (
    SELECT d.id, $NEXT_PERIOD AS period
    FROM interest_payment_jobs j JOIN time_deposits d ON d.id <= j.scope_max_deposit_id
    WHERE j.id = :job AND j.status = 'PROCESSING'
        AND $IN_SCOPE_UNRESOLVED
        AND NOT EXISTS (
            SELECT 1 FROM interest_payment_claims c WHERE c.time_deposit_id = d.id
        )
    ORDER BY COALESCE(d.last_interest_evaluated_period, DATE '-infinity'), d.id
    LIMIT :limit FOR UPDATE OF d SKIP LOCKED
), inserted AS (
    INSERT INTO interest_payment_claims
        (time_deposit_id, job_id, interest_period, status, claim_token, claimed_by, lease_until, attempts)
    SELECT id, :job, period, 'CLAIMED', gen_random_uuid(), :worker,
        clock_timestamp() + :leaseMs * INTERVAL '1 millisecond', 1
    FROM candidates
    ON CONFLICT (time_deposit_id) DO NOTHING
    RETURNING *
)
SELECT * FROM inserted
"""

private const val RECLAIM_DUE = RECLAIM_CANDIDATES + """
AND c.status = 'RETRY_PENDING' AND c.next_attempt_at <= statement_timestamp()
ORDER BY c.next_attempt_at, c.time_deposit_id
""" + ADVANCE_CLAIMS

private const val RECLAIM_EXPIRED = RECLAIM_CANDIDATES + """
AND c.status = 'CLAIMED' AND c.lease_until <= transaction_timestamp()
ORDER BY c.lease_until, c.time_deposit_id
""" + ADVANCE_CLAIMS
