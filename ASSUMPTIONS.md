# Assumptions

- **Repeated requests.** Every update request applies one month of interest to the current balance.
  Reusing a date applies interest again because the calculator never reads `lastInterestAppliedDate`.
- **Explicit dates.** Past and future as-of dates are accepted as calculation dates. Each request
  uses the balance currently stored, so a past date can replace a later interest stamp when the
  calculated interest is positive. The brief defines neither a date range nor historical balances.
- **Default date.** An omitted date means today in UTC, taken from an injected `Clock`. The brief
  leaves the time zone open, and UTC gives the same default across deployments.
- **Withdrawals.** The stored balance already reflects completed withdrawals. The retrieval endpoint
  includes them for reference. This preserves the calculator's existing inputs and avoids deducting
  the same withdrawal twice.
- **Stored balance precision.** The brief requires decimal storage and leaves scale open. Use
  PostgreSQL `NUMERIC` without a declared precision or scale. Write finite calculator balances as
  `BigDecimal.valueOf(balance)` and load them back with `doubleValue()` for the next run. This
  preserves the numeric `double` value across storage. A `basic` deposit starting at `17.89` reaches
  `18.02` after 12 eligible runs, while storing two decimal places after each run produces `18.01`.
  Expose the balance to two decimal places with `HALF_UP` on retrieval and use the persisted value
  for accruals. See [PostgreSQL numeric types](https://www.postgresql.org/docs/current/datatype-numeric.html)
  and [Java's double-to-decimal representation](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Double.html#toString(double)).
