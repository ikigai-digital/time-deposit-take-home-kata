package org.ikigaidigital.domain.interest;

import org.ikigaidigital.TimeDeposit;
import org.ikigaidigital.TimeDepositCalculator;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InterestPolicyExtensionTest {
    private static final LocalDate AS_OF_DATE = LocalDate.of(2024, 3, 1);

    @Test
    void appliesAnAdditionalPolicyAlongsideAnExistingOne() {
        var calculator = new TimeDepositCalculator(List.of(new BasicInterestPolicy(), new FlatBonusPolicy()));
        var basic = new TimeDeposit(1, "basic", 1200.00, AS_OF_DATE.minusDays(31));
        var bonus = new TimeDeposit(2, "flat-bonus", 1200.00, AS_OF_DATE);

        calculator.updateBalance(List.of(basic, bonus), AS_OF_DATE);

        assertThat(basic.getBalance()).isEqualTo(1201.00);
        assertThat(bonus.getBalance()).isEqualTo(1207.50);
        assertThat(bonus.getLastInterestAppliedDate()).isEqualTo(AS_OF_DATE);
    }

    @Test
    void rejectsTwoPoliciesForTheSamePlanType() {
        var policies = List.of(new BasicInterestPolicy(), new BasicInterestPolicy());

        assertThatThrownBy(() -> new TimeDepositCalculator(policies))
            .isInstanceOf(IllegalStateException.class);
    }

    private static final class FlatBonusPolicy implements InterestPolicy {
        @Override
        public String planType() {
            return "flat-bonus";
        }

        @Override
        public double monthlyInterest(double balance, long ageInDays) {
            return 7.50;
        }
    }
}
