package org.ikigaidigital.domain

import java.time.LocalDate
import java.time.YearMonth

class InterestPeriodPolicy {
    fun closedCutoff(requested: LocalDate, today: LocalDate): LocalDate? {
        require(requested <= today) { "The reference date cannot be in the future" }
        if (today == LocalDate.MIN) return null

        val latestClosedDay = minOf(requested, today.minusDays(1))
        val month = YearMonth.from(latestClosedDay)
        val close = month.atEndOfMonth()

        return if (close == latestClosedDay) close
        else if (month == YearMonth.from(LocalDate.MIN)) null
        else month.minusMonths(1).atEndOfMonth()
    }

    fun nextPeriod(deposit: DepositSnapshot, cutoff: LocalDate): LocalDate? {
        if (deposit.openedDate > cutoff || deposit.lastInterestEvaluatedPeriod?.let { it >= cutoff } == true) {
            return null
        }

        val period = deposit.lastInterestEvaluatedPeriod?.let { YearMonth.from(it).plusMonths(1) }
            ?: YearMonth.from(deposit.openedDate)
        return period.atEndOfMonth().takeIf { it <= cutoff }
    }
}
