package org.ikigaidigital

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.LocalDate

// Brackets are forbidden in JVM method names. Each test supplies a legal JVM name.
@Suppress("INVALID_CHARACTERS")
class TimeDepositCalculatorCharacterizationTest {
    private val referenceDate = LocalDate.of(2026, 2, 28)
    private val previousPayment = LocalDate.of(2026, 1, 31)
    private val calculator = TimeDepositCalculator()

    @Test
    @JvmName("cal01")
    @DisplayName("[CAL-01]keeps the Basic balance unchanged on days 29 and 30")
    fun `[CAL-01]keeps the Basic balance unchanged on days 29 and 30`() {
        assertBoundary("basic", 29, 12_000.00, null)
        assertBoundary("basic", 30, 12_000.00, null)
    }

    @Test
    @JvmName("cal02")
    @DisplayName("[CAL-02]credits Basic interest on day 31")
    fun `[CAL-02]credits Basic interest on day 31`() {
        assertBoundary("basic", 31, 12_010.00, referenceDate)
    }

    @Test
    @JvmName("cal03")
    @DisplayName("[CAL-03]keeps the Student balance unchanged on day 30")
    fun `[CAL-03]keeps the Student balance unchanged on day 30`() {
        assertBoundary("student", 30, 12_000.00, null)
    }

    @Test
    @JvmName("cal04")
    @DisplayName("[CAL-04]credits Student interest on days 31 and 365")
    fun `[CAL-04]credits Student interest on days 31 and 365`() {
        assertBoundary("student", 31, 12_030.00, referenceDate)
        assertBoundary("student", 365, 12_030.00, referenceDate)
    }

    @Test
    @JvmName("cal05")
    @DisplayName("[CAL-05]stops Student interest on day 366")
    fun `[CAL-05]stops Student interest on day 366`() {
        assertBoundary("student", 366, 12_000.00, null)
    }

    @Test
    @JvmName("cal06")
    @DisplayName("[CAL-06]keeps the Premium balance unchanged on days 44 and 45")
    fun `[CAL-06]keeps the Premium balance unchanged on days 44 and 45`() {
        assertBoundary("premium", 44, 12_000.00, null)
        assertBoundary("premium", 45, 12_000.00, null)
    }

    @Test
    @JvmName("cal07")
    @DisplayName("[CAL-07]credits Premium interest on day 46")
    fun `[CAL-07]credits Premium interest on day 46`() {
        assertBoundary("premium", 46, 12_050.00, referenceDate)
    }

    @Test
    @JvmName("cal08")
    @DisplayName("[CAL-08]leaves an unknown plan unchanged")
    fun `[CAL-08]leaves an unknown plan unchanged`() {
        assertBoundary("unknown", 100, 12_000.00, null)
    }

    @Test
    @JvmName("cal09")
    @DisplayName("[CAL-09]credits and compounds interest on two direct calls for the same date")
    fun `[CAL-09]credits and compounds interest on two direct calls for the same date`() {
        val deposit = deposit(1, "basic", 100, 12_000.00, previousPayment)
        calculator.updateBalance(listOf(deposit), referenceDate)
        assertDeposit(deposit, 12_010.00, referenceDate)

        calculator.updateBalance(listOf(deposit), referenceDate)
        assertDeposit(deposit, 12_020.01, referenceDate)
    }

    @Test
    @JvmName("cal10")
    @DisplayName("[CAL-10]calculates identical balances and dates for whole partitioned and singleton batches")
    fun `[CAL-10]calculates identical balances and dates for whole partitioned and singleton batches`() {
        val whole = mixedDeposits()
        val partitioned = mixedDeposits()
        val singletons = mixedDeposits()

        calculator.updateBalance(whole, referenceDate)
        calculator.updateBalance(partitioned.subList(0, 2), referenceDate)
        calculator.updateBalance(partitioned.subList(2, 4), referenceDate)
        for (deposit in singletons) {
            calculator.updateBalance(listOf(deposit), referenceDate)
        }

        for (result in listOf(whole, partitioned, singletons)) {
            assertDeposit(result[0], 12_010.00, referenceDate)
            assertDeposit(result[1], 12_030.00, referenceDate)
            assertDeposit(result[2], 12_050.00, referenceDate)
            assertDeposit(result[3], 12_000.00, null)
        }
    }

    @Test
    @JvmName("cal11")
    @DisplayName("[CAL-11]distinguishes zero raw interest from positive interest rounded to zero")
    fun `[CAL-11]distinguishes zero raw interest from positive interest rounded to zero`() {
        val zero = deposit(1, "basic", 100, 0.00, previousPayment)
        val roundedZero = deposit(2, "basic", 100, 0.01, previousPayment)
        calculator.updateBalance(listOf(zero, roundedZero), referenceDate)

        assertDeposit(zero, 0.00, previousPayment)
        // The starter writes the date from raw interest. Settlement checks the credit.
        assertDeposit(roundedZero, 0.01, referenceDate)
    }

    @Test
    @JvmName("cal12")
    @DisplayName("[CAL-12]replaces the previous payment date when interest is credited")
    fun `[CAL-12]replaces the previous payment date when interest is credited`() {
        val deposit = deposit(1, "premium", 100, 12_000.00, previousPayment)
        calculator.updateBalance(listOf(deposit), referenceDate)
        assertDeposit(deposit, 12_050.00, referenceDate)
    }

    @Test
    @JvmName("cal13")
    @DisplayName("[CAL-13]preserves the Java reference rounding near half a cent")
    fun `[CAL-13]preserves the Java reference rounding near half a cent`() {
        val below = deposit(1, "basic", 100, 5.99)
        val threshold = deposit(2, "basic", 100, 6.00)
        val above = deposit(3, "basic", 100, 6.01)
        val binaryBelowHalf = deposit(4, "basic", 100, 18.00)
        calculator.updateBalance(listOf(below, threshold, above, binaryBelowHalf), referenceDate)

        assertDeposit(below, 5.99, referenceDate)
        assertDeposit(threshold, 6.01, referenceDate)
        assertDeposit(above, 6.02, referenceDate)
        assertDeposit(binaryBelowHalf, 18.01, referenceDate)
    }

    @Test
    @JvmName("cal14")
    @DisplayName("[CAL-14]accepts an empty batch")
    fun `[CAL-14]accepts an empty batch`() {
        calculator.updateBalance(emptyList(), referenceDate)
    }

    private fun assertBoundary(plan: String, age: Long, balance: Double, paymentDate: LocalDate?) {
        val deposit = deposit(1, plan, age, 12_000.00)
        calculator.updateBalance(listOf(deposit), referenceDate)
        assertDeposit(deposit, balance, paymentDate)
    }

    private fun mixedDeposits() = listOf(
        deposit(1, "basic", 31, 12_000.00),
        deposit(2, "student", 365, 12_000.00),
        deposit(3, "premium", 46, 12_000.00),
        deposit(4, "unknown", 100, 12_000.00),
    )

    private fun deposit(id: Int, plan: String, age: Long, balance: Double, priorPayment: LocalDate? = null) =
        TimeDeposit(id, plan, balance, referenceDate.minusDays(age), priorPayment)

    private fun assertDeposit(deposit: TimeDeposit, balance: Double, paymentDate: LocalDate?) {
        assertThat(deposit.balance).isEqualTo(balance)
        assertThat(deposit.lastInterestAppliedDate).isEqualTo(paymentDate)
    }
}
