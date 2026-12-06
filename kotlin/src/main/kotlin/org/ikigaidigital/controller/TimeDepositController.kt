package org.ikigaidigital.controller

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import java.time.LocalDate
import org.ikigaidigital.domain.TimeDepositView
import org.ikigaidigital.service.InterestPaymentJobService
import org.ikigaidigital.service.TimeDepositService
import org.ikigaidigital.domain.JobReceipt
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

@RestController
@RequestMapping("/time-deposits")
class TimeDepositController(
    private val deposits: TimeDepositService,
    private val jobs: InterestPaymentJobService,
) {
    @GetMapping
    @Operation(summary = "Retrieve deposits and withdrawals with their committed booked balances")
    fun findAll(): List<TimeDepositView> = deposits.findAll()

    @PostMapping("/update-balances")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(
        summary = "Submit asynchronous settlement through the latest closed month",
        description = "The optional date defaults to business today. The receipt confirms durable submission. " +
            "Requests with the same cutoff return the original operation and its current status.",
    )
    @ApiResponse(responseCode = "202", description = "Job durably accepted or reused", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Date is malformed or in the future")
    fun updateBalances(
        @RequestParam(name = "date", required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        date: LocalDate?,
    ): JobReceipt = try {
        jobs.submit(date)
    } catch (invalid: IllegalArgumentException) {
        throw ResponseStatusException(HttpStatus.BAD_REQUEST, invalid.message, invalid)
    }
}
