package org.ikigaidigital.domain;

import java.time.LocalDate;

/** A time deposit. {@code lastInterestAppliedDate} is null until interest is first applied. */
public record TimeDeposit(int id, String planType, double balance, LocalDate openedDate,
                          LocalDate lastInterestAppliedDate) {

    public TimeDeposit(int id, String planType, double balance, LocalDate openedDate) {
        this(id, planType, balance, openedDate, null);
    }
}
