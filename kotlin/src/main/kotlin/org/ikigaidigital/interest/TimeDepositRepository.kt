package org.ikigaidigital.interest

interface TimeDepositRepository {
    fun findAllWithWithdrawals(): List<TimeDepositView>

    fun loadForClaims(claims: List<DepositClaim>): List<DepositSnapshot>

    fun updateFinancialState(command: SettlementCommand): Boolean
}
