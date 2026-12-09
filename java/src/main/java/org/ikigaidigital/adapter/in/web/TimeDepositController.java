package org.ikigaidigital.adapter.in.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.ikigaidigital.application.port.in.GetTimeDepositsUseCase;
import org.ikigaidigital.application.port.in.UpdateBalancesUseCase;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/time-deposits")
@Tag(name = "Time deposits")
class TimeDepositController {
    private final GetTimeDepositsUseCase getTimeDeposits;
    private final UpdateBalancesUseCase updateBalances;

    TimeDepositController(GetTimeDepositsUseCase getTimeDeposits, UpdateBalancesUseCase updateBalances) {
        this.getTimeDeposits = getTimeDeposits;
        this.updateBalances = updateBalances;
    }

    @GetMapping
    @Operation(summary = "Get all time deposits", description = "Returns every deposit with its withdrawals.")
    List<TimeDepositResponse> getTimeDeposits() {
        return getTimeDeposits.getTimeDeposits().stream().map(TimeDepositResponse::from).toList();
    }

    @PostMapping("/balance-updates")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Update the balances of all time deposits",
        description = "Adds one month of interest to every eligible deposit. Each call adds interest again, "
            + "including repeated calls with the same date.")
    @ApiResponse(responseCode = "204", description = "Balances updated")
    void updateBalances(
        @Parameter(description = "Calculation date in ISO format. Defaults to today in UTC.", example = "2024-03-01")
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) Optional<LocalDate> asOfDate
    ) {
        updateBalances.updateBalances(asOfDate);
    }
}
