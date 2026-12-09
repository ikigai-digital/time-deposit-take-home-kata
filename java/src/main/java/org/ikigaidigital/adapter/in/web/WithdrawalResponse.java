package org.ikigaidigital.adapter.in.web;

import io.swagger.v3.oas.annotations.media.Schema;
import org.ikigaidigital.application.WithdrawalDetails;

import java.math.BigDecimal;
import java.time.LocalDate;

@Schema(name = "Withdrawal")
record WithdrawalResponse(
    @Schema(example = "1") int id,
    @Schema(example = "25.50") BigDecimal amount,
    @Schema(example = "2024-02-10") LocalDate date
) {
    static WithdrawalResponse from(WithdrawalDetails withdrawal) {
        return new WithdrawalResponse(withdrawal.id(), withdrawal.amount(), withdrawal.date());
    }
}
