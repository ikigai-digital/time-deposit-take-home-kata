package org.ikigaidigital

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.context.annotation.Bean
import java.time.Clock
import java.time.ZoneId

@SpringBootApplication
class TimeDepositApplication {
    @Bean
    fun businessClock(@Value("\${interest-payment.business-timezone:UTC}") timezone: ZoneId): Clock =
        Clock.system(timezone)
}

fun main(args: Array<String>) {
    runApplication<TimeDepositApplication>(*args)
}
