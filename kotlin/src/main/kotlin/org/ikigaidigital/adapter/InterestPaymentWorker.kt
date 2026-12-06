package org.ikigaidigital.adapter

import org.ikigaidigital.interest.DepositClaimRepository
import org.ikigaidigital.interest.InterestPaymentJobService
import org.ikigaidigital.interest.TimeDepositService
import org.springframework.stereotype.Component

@Component
class InterestPaymentWorker(
    private val jobs: InterestPaymentJobService,
    private val claims: DepositClaimRepository,
    private val deposits: TimeDepositService,
) {
    fun tick(): Unit = throw UnsupportedOperationException("Interest payment polling is not implemented")
}
