---
paths:
  - "java/src/**/*.java"
---

# Interest calculation

- Keep the interest arithmetic in `double`, in the original order (`balance * rate / 12`), then round with
  `new BigDecimal(interest).setScale(2, RoundingMode.HALF_UP)`. Exact decimal arithmetic changes results:
  a `basic` deposit of 18.00 becomes 18.01 here, but 18.02 in pure `BigDecimal`.
- The returned balance can carry `double` noise past the second decimal. Round it to 2 places where it
  is converted to a decimal for storage, outside the calculator.
- `lastInterestAppliedDate` is stamped when the unrounded interest is above zero, even if it rounds to 0.00.
- Every call adds a month of interest, including repeat calls for the same date.
