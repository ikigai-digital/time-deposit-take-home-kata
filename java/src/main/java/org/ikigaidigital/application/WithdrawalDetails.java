package org.ikigaidigital.application;

import java.math.BigDecimal;
import java.time.LocalDate;

public record WithdrawalDetails(int id, BigDecimal amount, LocalDate date) {
}
