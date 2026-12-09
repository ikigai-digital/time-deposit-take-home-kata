package org.ikigaidigital.domain;

import org.ikigaidigital.domain.interest.BasicInterestPolicy;
import org.ikigaidigital.domain.interest.InterestPolicy;
import org.ikigaidigital.domain.interest.PremiumInterestPolicy;
import org.ikigaidigital.domain.interest.StudentInterestPolicy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public class TimeDepositCalculator {
    private final Map<String, InterestPolicy> policiesByPlanType;

    public TimeDepositCalculator() {
        this(List.of(new BasicInterestPolicy(), new StudentInterestPolicy(), new PremiumInterestPolicy()));
    }

    public TimeDepositCalculator(Collection<? extends InterestPolicy> policies) {
        this.policiesByPlanType = policies.stream()
            .collect(Collectors.toMap(InterestPolicy::planType, Function.identity()));
    }

    /** Returns the deposits, in the same order, with one month of interest applied as of {@code asOfDate}. */
    public List<TimeDeposit> updateBalance(List<TimeDeposit> deposits, LocalDate asOfDate) {
        return deposits.stream().map(deposit -> applyMonthlyInterest(deposit, asOfDate)).toList();
    }

    private TimeDeposit applyMonthlyInterest(TimeDeposit deposit, LocalDate asOfDate) {
        double interest = monthlyInterest(deposit, asOfDate);
        LocalDate lastInterestAppliedDate = interest > 0 ? asOfDate : deposit.lastInterestAppliedDate();

        return new TimeDeposit(deposit.id(), deposit.planType(), deposit.balance() + roundToCents(interest),
            deposit.openedDate(), lastInterestAppliedDate);
    }

    private double monthlyInterest(TimeDeposit deposit, LocalDate asOfDate) {
        InterestPolicy policy = policiesByPlanType.get(deposit.planType());
        if (policy == null) {
            return 0;
        }
        long ageInDays = ChronoUnit.DAYS.between(deposit.openedDate(), asOfDate);
        return policy.monthlyInterest(deposit.balance(), ageInDays);
    }

    // Rounds the exact binary value. BigDecimal.valueOf would change some results by a cent.
    private static double roundToCents(double interest) {
        return new BigDecimal(interest).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
