package org.ikigaidigital.adapter

import org.ikigaidigital.interest.InterestPaymentJobService
import org.ikigaidigital.interest.TimeDepositService
import org.springframework.web.bind.annotation.RestController

@RestController
class TimeDepositController(
    private val deposits: TimeDepositService,
    private val jobs: InterestPaymentJobService,
)
