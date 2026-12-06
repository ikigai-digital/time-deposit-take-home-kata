package org.ikigaidigital.adapter.persistence

import org.ikigaidigital.interest.DepositClaim
import org.ikigaidigital.interest.DepositSnapshot
import org.ikigaidigital.interest.SettlementCommand
import org.ikigaidigital.interest.TimeDepositRepository
import org.ikigaidigital.interest.TimeDepositView
import org.springframework.stereotype.Repository

@Repository
class PostgresTimeDepositRepository : TimeDepositRepository {
    override fun findAllWithWithdrawals(): List<TimeDepositView> =
        throw UnsupportedOperationException("Deposit retrieval is not implemented")

    override fun loadForClaims(claims: List<DepositClaim>): List<DepositSnapshot> =
        throw UnsupportedOperationException("Deposit snapshot loading is not implemented")

    override fun updateFinancialState(command: SettlementCommand): Boolean =
        throw UnsupportedOperationException("Conditional financial updates is not implemented")
}
