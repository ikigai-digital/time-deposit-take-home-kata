package org.ikigaidigital.adapter.in.web;

import io.swagger.v3.oas.annotations.media.Schema;
import org.ikigaidigital.application.TimeDepositDetails;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Schema(name = "TimeDeposit")
record TimeDepositResponse(
    @Schema(example = "1") int id,
    @Schema(example = "basic") String planType,
    @Schema(description = "Rounded to two decimal places", example = "1201.00") BigDecimal balance,
    @Schema(example = "2024-01-01") LocalDate openedDate,
    @Schema(description = "Null until interest is first applied", example = "2024-03-01", nullable = true)
    LocalDate lastInterestAppliedDate,
    List<WithdrawalResponse> withdrawals
) {
    static TimeDepositResponse from(TimeDepositDetails deposit) {
        return new TimeDepositResponse(deposit.id(), deposit.planType(), deposit.balance(), deposit.openedDate(),
            deposit.lastInterestAppliedDate(), deposit.withdrawals().stream().map(WithdrawalResponse::from).toList());
    }
}
