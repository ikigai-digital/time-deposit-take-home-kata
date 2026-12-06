package org.ikigaidigital.domain.interest

import java.math.BigDecimal
import java.time.LocalDate
import org.assertj.core.api.Assertions.assertThat
import org.ikigaidigital.domain.DepositSnapshot
import org.ikigaidigital.domain.HistoricalBalanceResolver
import org.ikigaidigital.domain.Withdrawal
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@Suppress("INVALID_CHARACTERS")
class HistoricalBalanceResolverTest {
    private val februaryClose = LocalDate.of(2026, 2, 28)
    private val history = HistoricalBalanceResolver()

    @Test
    @JvmName("bus12")
    @DisplayName("[BUS-12]reconstructs the historical input after each prior catch up credit")
    fun `[BUS-12]reconstructs the historical input after each prior catch up credit`() {
        val withdrawals = listOf(
            withdrawal(1, "1000.00", "2026-02-15"),
            withdrawal(2, "2000.00", "2026-03-10"),
            withdrawal(3, "500.00", "2026-04-12"),
        )

        assertHistoricalBalance("8500.00", "2026-02-28", "11000.00", withdrawals)
        assertHistoricalBalance("8509.17", "2026-03-31", "9009.17", withdrawals)
        assertHistoricalBalance("8516.68", "2026-04-30", "8516.68", withdrawals)
    }

    @Test
    @JvmName("bus13")
    @DisplayName("[BUS-13]reverses a later withdrawal only in the historical balance")
    fun `[BUS-13]reverses a later withdrawal only in the historical balance`() {
        val deposit = deposit("8000.00", listOf(withdrawal(1, "1000.00", "2026-03-15")))

        assertThat(history.resolve(deposit, februaryClose)).isEqualByComparingTo("9000.00")
        assertThat(deposit.bookedBalance).isEqualByComparingTo("8000.00")
    }

    @Test
    @JvmName("bus14")
    @DisplayName("[BUS-14]includes withdrawals on the close date and reverses the next day")
    fun `[BUS-14]includes withdrawals on the close date and reverses the next day`() {
        val deposit = deposit("8000.00", listOf(
            withdrawal(1, "400.00", "2026-02-28"),
            withdrawal(2, "1000.00", "2026-03-01"),
        ))

        assertThat(history.resolve(deposit, februaryClose)).isEqualByComparingTo("9000.00")
    }

    @Test
    @JvmName("bus15")
    @DisplayName("[BUS-15]reverses all subsequent movements including those after the job cutoff")
    fun `[BUS-15]reverses all subsequent movements including those after the job cutoff`() {
        val deposit = deposit("8000.00", listOf(
            withdrawal(1, "200.00", "2026-02-27"),
            withdrawal(2, "1000.00", "2026-03-01"),
            withdrawal(3, "700.00", "2026-05-10"),
        ))

        assertThat(history.resolve(deposit, februaryClose)).isEqualByComparingTo("9700.00")
    }

    private fun assertHistoricalBalance(booked: String, close: String, expected: String, withdrawals: List<Withdrawal>) {
        assertThat(history.resolve(deposit(booked, withdrawals), LocalDate.parse(close)))
            .isEqualByComparingTo(expected)
    }

    private fun deposit(balance: String, withdrawals: List<Withdrawal>) = DepositSnapshot(
        1, "basic", BigDecimal(balance), LocalDate.of(2025, 1, 1), null, null, 0, withdrawals,
    )

    private fun withdrawal(id: Int, amount: String, date: String) =
        Withdrawal(id, 1, BigDecimal(amount), LocalDate.parse(date))
}
