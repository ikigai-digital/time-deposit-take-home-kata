package org.ikigaidigital.domain.interest;

/** Interest rules of one plan type. */
public interface InterestPolicy {

    String planType();

    /** Returns one month of unrounded interest, or zero when the deposit is not eligible. */
    double monthlyInterest(double balance, long ageInDays);
}
