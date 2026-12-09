package org.ikigaidigital;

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

    public void updateBalance(List<TimeDeposit> deposits, LocalDate asOfDate) {
        for (TimeDeposit deposit : deposits) {
            double interest = monthlyInterest(deposit, asOfDate);

            deposit.setBalance(deposit.getBalance() + roundToCents(interest));
            if (interest > 0) {
                deposit.setLastInterestAppliedDate(asOfDate);
            }
        }
    }

    private double monthlyInterest(TimeDeposit deposit, LocalDate asOfDate) {
        InterestPolicy policy = policiesByPlanType.get(deposit.getPlanType());
        if (policy == null) {
            return 0;
        }
        long ageInDays = ChronoUnit.DAYS.between(deposit.getOpenedDate(), asOfDate);
        return policy.monthlyInterest(deposit.getBalance(), ageInDays);
    }

    // Rounds the exact binary value. BigDecimal.valueOf would change some results by a cent.
    private static double roundToCents(double interest) {
        return new BigDecimal(interest).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
