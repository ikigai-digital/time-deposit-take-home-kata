---
paths:
  - "java/src/test/**/*.java"
---

# Tests

- Expected balances are literals, obtained by running the original calculator.
- Pin the calculator's behaviour before refactoring it. Cover both sides of each age boundary
  (30/31, 45/46, 365/366), an unknown plan, a repeat run, and the 18.00 `basic` rounding case.
- Pass explicit dates, so results do not depend on the day the tests run.
