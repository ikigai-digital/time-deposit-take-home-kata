package org.ikigaidigital.observability

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import java.util.concurrent.TimeUnit
import org.springframework.stereotype.Component
import org.springframework.transaction.TransactionExecution
import org.springframework.transaction.TransactionExecutionListener

@Component
class ProcessingPhaseMetrics(registry: MeterRegistry) : TransactionExecutionListener {
    val claimAcquisition = registry.timer("interest.payment.phase", "phase", "claim_acquisition")
    val depositLoading = registry.timer("interest.payment.phase", "phase", "deposit_loading")
    val withdrawalLoading = registry.timer("interest.payment.phase", "phase", "withdrawal_loading")
    val historicalBalance = registry.timer("interest.payment.phase", "phase", "historical_balance")
    val interestCalculation = registry.timer("interest.payment.phase", "phase", "interest_calculation")
    val settlement = registry.timer("interest.payment.phase", "phase", "settlement")
    val leaseRenewal = registry.timer("interest.payment.phase", "phase", "lease_renewal")
    val jobFinalization = registry.timer("interest.payment.phase", "phase", "job_finalization")
    private val transactionCommit = registry.timer("interest.payment.phase", "phase", "transaction_commit")
    // A synchronization can commit another transaction before the outer commit callback finishes.
    private val commitStarts = ThreadLocal.withInitial { mutableMapOf<TransactionExecution, Long>() }

    override fun beforeCommit(transaction: TransactionExecution) {
        commitStarts.get()[transaction] = System.nanoTime()
    }

    override fun afterCommit(transaction: TransactionExecution, commitFailure: Throwable?) {
        finishCommit(transaction)
    }

    override fun afterRollback(transaction: TransactionExecution, rollbackFailure: Throwable?) {
        finishCommit(transaction)
    }

    private fun finishCommit(transaction: TransactionExecution) {
        val started = commitStarts.get().remove(transaction) ?: return
        transactionCommit.record(System.nanoTime() - started, TimeUnit.NANOSECONDS)
    }
}

internal inline fun <T> Timer.measure(action: () -> T): T {
    val started = System.nanoTime()
    try {
        return action()
    } finally {
        record(System.nanoTime() - started, TimeUnit.NANOSECONDS)
    }
}
