---
paths:
  - "java/src/**/*.java"
---

# Interest calculation

- Keep the interest arithmetic in `double`, in the original order (`balance * rate / 12`), then round with
  `new BigDecimal(interest).setScale(2, RoundingMode.HALF_UP)`. Exact decimal arithmetic changes results:
  a `basic` deposit of 18.00 becomes 18.01 here, but 18.02 in pure `BigDecimal`.
- Preserve the calculated balance across storage and reloads. Use PostgreSQL `NUMERIC` without a
  fixed scale and `BigDecimal.valueOf(balance)` for writes. Round the balance to two decimal places
  only for retrieval responses, as described in `ASSUMPTIONS.md`.
- `lastInterestAppliedDate` is stamped when the unrounded interest is above zero, even if it rounds to 0.00.
- Every call adds a month of interest, including repeat calls for the same date.
- `TimeDeposit` is immutable: `updateBalance` returns new deposits in the input order.
