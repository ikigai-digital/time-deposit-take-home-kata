package org.ikigaidigital.config;

import org.ikigaidigital.domain.TimeDepositCalculator;
import org.ikigaidigital.application.GetTimeDepositsService;
import org.ikigaidigital.application.UpdateBalancesService;
import org.ikigaidigital.application.port.in.GetTimeDepositsUseCase;
import org.ikigaidigital.application.port.in.UpdateBalancesUseCase;
import org.ikigaidigital.application.port.out.LoadTimeDepositsPort;
import org.ikigaidigital.application.port.out.UpdateTimeDepositsPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
class ApplicationConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    TimeDepositCalculator timeDepositCalculator() {
        return new TimeDepositCalculator();
    }

    @Bean
    GetTimeDepositsUseCase getTimeDepositsUseCase(LoadTimeDepositsPort loadTimeDeposits) {
        return new GetTimeDepositsService(loadTimeDeposits);
    }

    @Bean
    UpdateBalancesUseCase updateBalancesUseCase(UpdateTimeDepositsPort updateTimeDeposits,
                                                TimeDepositCalculator calculator, Clock clock) {
        return new UpdateBalancesService(updateTimeDeposits, calculator, clock);
    }
}
