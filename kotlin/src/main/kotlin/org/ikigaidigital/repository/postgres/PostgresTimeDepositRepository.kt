package org.ikigaidigital.repository.postgres

import org.ikigaidigital.domain.DepositClaim
import org.ikigaidigital.domain.DepositSnapshot
import org.ikigaidigital.domain.SettlementCommand
import org.ikigaidigital.domain.TimeDepositView
import org.ikigaidigital.domain.Withdrawal
import org.ikigaidigital.domain.WithdrawalView
import org.ikigaidigital.observability.ProcessingPhaseMetrics
import org.ikigaidigital.observability.measure
import org.ikigaidigital.repository.TimeDepositRepository
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

@Repository
class PostgresTimeDepositRepository(
    private val jdbc: NamedParameterJdbcTemplate,
    private val phases: ProcessingPhaseMetrics,
) : TimeDepositRepository {
    private val depositRow = RowMapper { row, _ ->
        DepositSnapshot(
            row.getInt("id"),
            row.getString("plan_type"),
            row.getBigDecimal("balance"),
            row.getObject("opened_date", LocalDate::class.java),
            row.getObject("last_interest_applied_date", LocalDate::class.java),
            row.getObject("last_interest_evaluated_period", LocalDate::class.java),
            row.getLong("version"),
            emptyList(),
        )
    }

    private val withdrawalRow = RowMapper { row, _ ->
        Withdrawal(
            row.getInt("id"),
            row.getInt("time_deposit_id"),
            row.getBigDecimal("amount"),
            row.getObject("date", LocalDate::class.java),
        )
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun findAllWithWithdrawals(): List<TimeDepositView> {
        val deposits = jdbc.query("SELECT * FROM time_deposits ORDER BY id", depositRow)
        val withdrawalsByDeposit = jdbc.query(
            "SELECT * FROM withdrawals ORDER BY time_deposit_id, date, id",
            withdrawalRow,
        ).groupBy { it.timeDepositId }

        return deposits.map { deposit ->
            val movements = withdrawalsByDeposit[deposit.id].orEmpty().map {
                WithdrawalView(it.id, it.amount, it.date)
            }
            TimeDepositView(
                deposit.id, deposit.planType, deposit.bookedBalance, deposit.openedDate,
                deposit.lastInterestAppliedDate, movements,
            )
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    override fun loadForClaims(claims: List<DepositClaim>): List<DepositSnapshot> {
        if (claims.isEmpty()) return emptyList()

        val periods = claims.groupBy { it.identity.depositId }
            .mapValues { (_, entries) -> entries.minOf { it.identity.interestPeriod } }
        val deposits = phases.depositLoading.measure {
            jdbc.query(
                "SELECT * FROM time_deposits WHERE id IN (:ids)", mapOf("ids" to periods.keys), depositRow,
            )
        }
        val withdrawals = phases.withdrawalLoading.measure {
            jdbc.query(
                """
                SELECT * FROM withdrawals
                WHERE time_deposit_id IN (:ids) AND date > :earliest
                ORDER BY time_deposit_id, date, id
                """.trimIndent(),
                mapOf("ids" to periods.keys, "earliest" to periods.values.min()),
                withdrawalRow,
            )
        }
        val withdrawalsByDeposit = withdrawals.groupBy { it.timeDepositId }

        return deposits.map { deposit ->
            val period = periods.getValue(deposit.id)
            val history = withdrawalsByDeposit[deposit.id].orEmpty().filter { it.date > period }
            deposit.copy(withdrawals = history)
        }
    }

    @Transactional
    override fun updateFinancialState(command: SettlementCommand): Boolean =
        jdbc.update(
            """
            UPDATE time_deposits
            SET balance = balance + :delta,
                last_interest_applied_date = CASE WHEN :delta > 0 THEN :period ELSE last_interest_applied_date END,
                last_interest_evaluated_period = :period,
                version = version + 1
            WHERE id = :id AND version = :version
                AND last_interest_evaluated_period IS NOT DISTINCT FROM CAST(:previous AS date)
            """.trimIndent(),
            mapOf(
                "id" to command.claim.depositId,
                "version" to command.expectedVersion,
                "previous" to command.expectedPreviousPeriod,
                "period" to command.referenceDate,
                "delta" to command.interestDelta,
            ),
        ) == 1

    internal fun countUnresolved(): Long = checkNotNull(jdbc.queryForObject(
        """
        SELECT count(*) FROM interest_payment_jobs j JOIN time_deposits d ON $IN_SCOPE_UNRESOLVED
        WHERE j.status = 'PROCESSING'
        """.trimIndent(),
        emptyMap<String, Any>(), Long::class.javaObjectType,
    ))
}
