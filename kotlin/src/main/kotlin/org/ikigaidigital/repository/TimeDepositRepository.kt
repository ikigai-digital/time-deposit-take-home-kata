package org.ikigaidigital.repository

import org.ikigaidigital.domain.TimeDepositView
import org.ikigaidigital.domain.SettlementCommand
import org.ikigaidigital.domain.DepositClaim
import org.ikigaidigital.domain.DepositSnapshot

interface TimeDepositRepository {
    fun findAllWithWithdrawals(): List<TimeDepositView>

    fun loadForClaims(claims: List<DepositClaim>): List<DepositSnapshot>

    fun updateFinancialState(command: SettlementCommand): Boolean
}
