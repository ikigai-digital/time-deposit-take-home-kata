package org.ikigaidigital.domain.interest;

public final class BasicInterestPolicy implements InterestPolicy {
    private static final double ANNUAL_RATE = 0.01;

    @Override
    public String planType() {
        return "basic";
    }

    @Override
    public double monthlyInterest(double balance, long ageInDays) {
        return ageInDays > 30 ? balance * ANNUAL_RATE / 12 : 0;
    }
}
