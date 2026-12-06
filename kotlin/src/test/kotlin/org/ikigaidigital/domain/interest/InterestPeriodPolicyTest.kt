package org.ikigaidigital.domain.interest

import java.math.BigDecimal
import java.time.LocalDate
import org.assertj.core.api.Assertions.assertThat
import org.ikigaidigital.domain.DepositSnapshot
import org.ikigaidigital.domain.InterestPeriodPolicy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@Suppress("INVALID_CHARACTERS")
class InterestPeriodPolicyTest {
    private val policy = InterestPeriodPolicy()

    @Test
    @JvmName("bus02")
    @DisplayName("[BUS-02]includes a month end only after the reference day has closed")
    fun `[BUS-02]includes a month end only after the reference day has closed`() {
        assertCutoff("2026-04-15", "2026-04-15", "2026-03-31")
        assertCutoff("2026-04-30", "2026-04-30", "2026-03-31")
        assertCutoff("2026-04-30", "2026-05-01", "2026-04-30")
        assertCutoff("2026-02-28", "2026-03-03", "2026-02-28")
    }

    @Test
    @JvmName("bus04")
    @DisplayName("[BUS-04]finds consecutive month ends across the new year and leap February")
    fun `[BUS-04]finds consecutive month ends across the new year and leap February`() {
        assertNextPeriod("2023-12-31", "2024-01-31")
        assertNextPeriod("2024-01-31", "2024-02-29")
        assertNextPeriod("2024-02-29", "2024-03-31")
        assertNextPeriod("2024-03-31", "2024-04-30")
    }

    @Test
    @JvmName("bus06")
    @DisplayName("[BUS-06]starts with opening month and never evaluates a period before opening")
    fun `[BUS-06]starts with opening month and never evaluates a period before opening`() {
        val deposit = deposit("2026-01-10", null)

        assertThat(policy.nextPeriod(deposit, LocalDate.of(2026, 4, 30)))
            .isEqualTo(LocalDate.of(2026, 1, 31))
        assertThat(policy.nextPeriod(deposit, LocalDate.of(2025, 12, 31))).isNull()
    }

    @Test
    @JvmName("bus22")
    @DisplayName("[BUS-22]does not reopen a period at or before the watermark")
    fun `[BUS-22]does not reopen a period at or before the watermark`() {
        val cutoff = LocalDate.of(2026, 2, 28)

        assertThat(policy.nextPeriod(deposit("2026-01-10", cutoff), cutoff)).isNull()
        assertThat(policy.nextPeriod(deposit("2026-01-10", LocalDate.of(2026, 3, 31)), cutoff)).isNull()
    }

    private fun assertCutoff(requested: String, today: String, expected: String) {
        assertThat(policy.closedCutoff(LocalDate.parse(requested), LocalDate.parse(today)))
            .isEqualTo(LocalDate.parse(expected))
    }

    private fun assertNextPeriod(watermark: String, next: String) {
        val deposit = deposit("2023-11-15", LocalDate.parse(watermark))

        assertThat(policy.nextPeriod(deposit, LocalDate.of(2024, 4, 30))).isEqualTo(LocalDate.parse(next))
    }

    private fun deposit(opened: String, watermark: LocalDate?) = DepositSnapshot(
        1, "basic", BigDecimal("12000.00"), LocalDate.parse(opened), null, watermark, 0, emptyList(),
    )
}
