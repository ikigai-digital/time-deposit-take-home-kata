package org.ikigaidigital;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TimeDepositCalculatorTest {
    private static final LocalDate AS_OF_DATE = LocalDate.of(2024, 3, 1);

    private final TimeDepositCalculator calculator = new TimeDepositCalculator();

    @Test
    void basicStartsEarningAfterThirtyDays() {
        var day30 = new TimeDeposit(1, "basic", 1200.00, AS_OF_DATE.minusDays(30));
        var day31 = new TimeDeposit(2, "basic", 1200.00, AS_OF_DATE.minusDays(31));

        calculator.updateBalance(List.of(day30, day31), AS_OF_DATE);

        assertThat(day30.getBalance()).isEqualTo(1200.00);
        assertThat(day30.getLastInterestAppliedDate()).isNull();
        assertThat(day31.getBalance()).isEqualTo(1201.00);
        assertThat(day31.getLastInterestAppliedDate()).isEqualTo(AS_OF_DATE);
    }

    @Test
    void studentStartsEarningAfterThirtyDays() {
        var day30 = new TimeDeposit(1, "student", 1200.00, AS_OF_DATE.minusDays(30));
        var day31 = new TimeDeposit(2, "student", 1200.00, AS_OF_DATE.minusDays(31));

        calculator.updateBalance(List.of(day30, day31), AS_OF_DATE);

        assertThat(day30.getBalance()).isEqualTo(1200.00);
        assertThat(day30.getLastInterestAppliedDate()).isNull();
        assertThat(day31.getBalance()).isEqualTo(1203.00);
        assertThat(day31.getLastInterestAppliedDate()).isEqualTo(AS_OF_DATE);
    }

    @Test
    void studentStopsEarningOnDay366() {
        var day365 = new TimeDeposit(1, "student", 1200.00, AS_OF_DATE.minusDays(365));
        var priorInterestDate = AS_OF_DATE.minusDays(1);
        var day366 = new TimeDeposit(2, "student", 1200.00, AS_OF_DATE.minusDays(366), priorInterestDate);

        calculator.updateBalance(List.of(day365, day366), AS_OF_DATE);

        assertThat(day365.getBalance()).isEqualTo(1203.00);
        assertThat(day365.getLastInterestAppliedDate()).isEqualTo(AS_OF_DATE);
        assertThat(day366.getBalance()).isEqualTo(1200.00);
        assertThat(day366.getLastInterestAppliedDate()).isEqualTo(priorInterestDate);
    }

    @Test
    void premiumStartsEarningAfterFortyFiveDays() {
        var day45 = new TimeDeposit(1, "premium", 1200.00, AS_OF_DATE.minusDays(45));
        var day46 = new TimeDeposit(2, "premium", 1200.00, AS_OF_DATE.minusDays(46));

        calculator.updateBalance(List.of(day45, day46), AS_OF_DATE);

        assertThat(day45.getBalance()).isEqualTo(1200.00);
        assertThat(day45.getLastInterestAppliedDate()).isNull();
        assertThat(day46.getBalance()).isEqualTo(1205.00);
        assertThat(day46.getLastInterestAppliedDate()).isEqualTo(AS_OF_DATE);
    }

    @Test
    void unknownPlanEarnsNoInterest() {
        var deposit = new TimeDeposit(1, "unknown", 1200.00, AS_OF_DATE.minusDays(90));

        calculator.updateBalance(List.of(deposit), AS_OF_DATE);

        assertThat(deposit.getBalance()).isEqualTo(1200.00);
        assertThat(deposit.getLastInterestAppliedDate()).isNull();
    }

    @Test
    void roundsBasicInterestOnAnEighteenUnitBalanceToOneCent() {
        var deposit = new TimeDeposit(1, "basic", 18.00, AS_OF_DATE.minusDays(31));

        calculator.updateBalance(List.of(deposit), AS_OF_DATE);

        assertThat(deposit.getBalance()).isEqualTo(18.01);
        assertThat(deposit.getLastInterestAppliedDate()).isEqualTo(AS_OF_DATE);
    }

    @Test
    void compoundsInterestWhenTheSameDateIsUsedAgain() {
        var deposits = List.of(new TimeDeposit(1, "basic", 18.00, AS_OF_DATE.minusDays(31)));

        calculator.updateBalance(deposits, AS_OF_DATE);
        calculator.updateBalance(deposits, AS_OF_DATE);

        assertThat(deposits.getFirst().getBalance()).isEqualTo(18.03);
        assertThat(deposits.getFirst().getLastInterestAppliedDate()).isEqualTo(AS_OF_DATE);
    }

    @Test
    void stampsTheDateWhenPositiveInterestRoundsToZero() {
        var priorInterestDate = AS_OF_DATE.minusDays(1);
        var deposit = new TimeDeposit(1, "basic", 1.00, AS_OF_DATE.minusDays(31), priorInterestDate);

        calculator.updateBalance(List.of(deposit), AS_OF_DATE);

        assertThat(deposit.getBalance()).isEqualTo(1.00);
        assertThat(deposit.getLastInterestAppliedDate()).isEqualTo(AS_OF_DATE);
    }

    @Test
    void keepsTheBalancePrecisionThatAffectsTheNextAccrual() {
        var deposit = new TimeDeposit(1, "basic", 17.89, AS_OF_DATE.minusDays(46));
        var deposits = List.of(deposit);

        for (int run = 0; run < 11; run++) {
            calculator.updateBalance(deposits, AS_OF_DATE);
        }
        assertThat(deposit.getBalance()).isEqualTo(18.000000000000018);

        calculator.updateBalance(deposits, AS_OF_DATE);

        assertThat(deposit.getBalance()).isEqualTo(18.020000000000017);
    }
}
