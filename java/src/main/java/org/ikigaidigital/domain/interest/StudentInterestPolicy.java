package org.ikigaidigital.domain.interest;

public final class StudentInterestPolicy implements InterestPolicy {
    private static final double ANNUAL_RATE = 0.03;

    @Override
    public String planType() {
        return "student";
    }

    @Override
    public double monthlyInterest(double balance, long ageInDays) {
        return ageInDays > 30 && ageInDays < 366 ? balance * ANNUAL_RATE / 12 : 0;
    }
}
