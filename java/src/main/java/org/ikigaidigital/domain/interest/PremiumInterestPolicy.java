package org.ikigaidigital.domain.interest;

public final class PremiumInterestPolicy implements InterestPolicy {
    private static final double ANNUAL_RATE = 0.05;

    @Override
    public String planType() {
        return "premium";
    }

    @Override
    public double monthlyInterest(double balance, long ageInDays) {
        return ageInDays > 45 ? balance * ANNUAL_RATE / 12 : 0;
    }
}
