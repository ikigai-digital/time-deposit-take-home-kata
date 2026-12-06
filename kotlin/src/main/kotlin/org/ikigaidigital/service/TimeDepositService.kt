package org.ikigaidigital.service

import java.time.LocalDate
import org.ikigaidigital.TimeDeposit
import org.ikigaidigital.domain.OperationFailure
import org.ikigaidigital.observability.ProcessingPhaseMetrics
import org.ikigaidigital.observability.classifyOperationFailure
import org.ikigaidigital.observability.measure
import org.ikigaidigital.repository.DepositClaimRepository
import org.ikigaidigital.repository.TimeDepositRepository
import org.ikigaidigital.domain.TimeDepositView
import org.ikigaidigital.domain.CalculatedInterest
import org.ikigaidigital.domain.CalculatorAdapter
import org.ikigaidigital.domain.PreparedDeposit
import org.ikigaidigital.domain.ProcessingResult
import org.ikigaidigital.domain.SettlementCommand
import org.ikigaidigital.domain.SettlementOutcome
import org.ikigaidigital.domain.ClaimIdentity
import org.ikigaidigital.domain.DepositClaim
import org.ikigaidigital.domain.HistoricalBalanceResolver
import org.ikigaidigital.domain.InterestPeriodPolicy
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionException
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionTemplate

@Service
class TimeDepositService(
    private val deposits: TimeDepositRepository,
    private val claims: DepositClaimRepository,
    private val periodPolicy: InterestPeriodPolicy,
    private val history: HistoricalBalanceResolver,
    private val calculator: CalculatorAdapter,
    transactions: TransactionTemplate,
    private val phases: ProcessingPhaseMetrics,
) {
    private val settlement = TransactionTemplate(checkNotNull(transactions.transactionManager)).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    fun findAll(): List<TimeDepositView> = deposits.findAllWithWithdrawals()

    fun processInterestBatch(
        batch: List<DepositClaim>,
        cutoff: LocalDate,
        ownsClaim: (ClaimIdentity) -> Boolean = { true },
    ): List<ProcessingResult> {
        val snapshots = try {
            deposits.loadForClaims(batch.filter { ownsClaim(it.identity) }).associateBy { it.id }
        } catch (error: DataAccessException) {
            val details = classifyOperationFailure(error)
            return batch.map { failure(it.identity, "snapshot_read_failed", details = details) }
        } catch (error: TransactionException) {
            val details = classifyOperationFailure(error)
            return batch.map { failure(it.identity, "snapshot_transaction_failed", details = details) }
        }

        val results = mutableMapOf<ClaimIdentity, ProcessingResult>()
        val prepared = batch.mapNotNull { claim ->
            val identity = claim.identity
            val snapshot = snapshots[identity.depositId]
            val period = identity.interestPeriod

            when {
                !ownsClaim(identity) || snapshot == null -> {
                    results[identity] = ProcessingResult(identity, SettlementOutcome.STALE_CLAIM)
                    null
                }
                snapshot.lastInterestEvaluatedPeriod?.let { it >= period } == true -> {
                    results[identity] = releaseResolved(identity)
                    null
                }
                periodPolicy.nextPeriod(snapshot, cutoff) != period -> {
                    results[identity] = ProcessingResult(identity, SettlementOutcome.STALE_CLAIM)
                    null
                }
                else -> {
                    val balance = phases.historicalBalance.measure { history.resolve(snapshot, period) }
                    val input = TimeDeposit(
                        snapshot.id, snapshot.planType, balance.toDouble(),
                        snapshot.openedDate, snapshot.lastInterestAppliedDate,
                    )

                    PreparedDeposit(claim, snapshot, input, balance)
                }
            }
        }

        for ((period, group) in prepared.groupBy { it.claim.identity.interestPeriod }) {
            val current = group.filter { ownsClaim(it.claim.identity) }
            if (current.isEmpty()) continue

            val calculated = try {
                phases.interestCalculation.measure { calculator.calculate(current, period) }
            } catch (_: IllegalArgumentException) {
                // Isolate invalid calculator inputs so peers in the same period can still settle.
                current.filter { ownsClaim(it.claim.identity) }.flatMap { entry ->
                    try {
                        phases.interestCalculation.measure { calculator.calculate(listOf(entry), period) }
                    } catch (_: IllegalArgumentException) {
                        val identity = entry.claim.identity
                        results[identity] = failure(identity, "invalid_calculator_input", retryable = false)
                        emptyList()
                    }
                }
            }

            for (result in calculated) {
                val identity = result.preparedDeposit.claim.identity
                if (ownsClaim(identity)) {
                    results[identity] = settle(result)
                }
            }
        }

        return batch.map { results[it.identity] ?: ProcessingResult(it.identity, SettlementOutcome.STALE_CLAIM) }
    }

    private fun releaseResolved(identity: ClaimIdentity): ProcessingResult = inSettlement(identity) {
        if (claims.lockAndValidate(identity) && claims.release(identity)) SettlementOutcome.ALREADY_RESOLVED
        else SettlementOutcome.STALE_CLAIM
    }

    private fun settle(calculated: CalculatedInterest): ProcessingResult {
        val (claim, snapshot) = calculated.preparedDeposit
        val identity = claim.identity

        val command = SettlementCommand(
            identity, snapshot.version, snapshot.lastInterestEvaluatedPeriod, identity.interestPeriod, calculated.delta,
        )

        return inSettlement(identity) { status ->
            when {
                !claims.lockAndValidate(identity) -> SettlementOutcome.STALE_CLAIM
                !deposits.updateFinancialState(command) -> {
                    status.setRollbackOnly()
                    SettlementOutcome.STALE_VERSION
                }
                !claims.release(identity) -> {
                    status.setRollbackOnly()
                    SettlementOutcome.STALE_CLAIM
                }
                else -> SettlementOutcome.SETTLED
            }
        }
    }

    private fun inSettlement(
        identity: ClaimIdentity,
        action: (TransactionStatus) -> SettlementOutcome,
    ): ProcessingResult = try {
        val outcome = settlement.execute { status -> phases.settlement.measure { action(status) } }
        ProcessingResult(identity, checkNotNull(outcome))
    } catch (error: DataAccessException) {
        failure(identity, "settlement_database_error", details = classifyOperationFailure(error))
    } catch (error: TransactionException) {
        failure(identity, "settlement_transaction_error", details = classifyOperationFailure(error))
    }

    private fun failure(
        identity: ClaimIdentity,
        reason: String,
        details: OperationFailure? = null,
        retryable: Boolean = details?.retryable ?: true,
    ) = ProcessingResult(identity, SettlementOutcome.TECHNICAL_FAILURE, reason, retryable, details)
}
