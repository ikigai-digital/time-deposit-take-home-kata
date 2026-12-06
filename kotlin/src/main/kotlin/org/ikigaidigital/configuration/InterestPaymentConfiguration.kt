package org.ikigaidigital.configuration

import org.ikigaidigital.domain.HistoricalBalanceResolver
import org.ikigaidigital.domain.InterestPeriodPolicy
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock
import java.time.ZoneId

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(WorkerProperties::class)
class InterestPaymentConfiguration {
    @Bean
    fun businessClock(@Value($$"${interest-payment.business-timezone:UTC}") timezone: ZoneId): Clock =
        Clock.system(timezone)

    @Bean
    fun interestPeriodPolicy() = InterestPeriodPolicy()

    @Bean
    fun historicalBalanceResolver() = HistoricalBalanceResolver()
}
