# Assumptions

The supplied calculator defines the interest calculation rules for a single monthly evaluation. It remains unchanged. The following assumptions define how the surrounding application manages financial periods, executes interest payments consistently and handles scenarios not explicitly specified in the kata.

## 1. Calendar and reference dates

The bank uses UTC as its business timezone.

Interest is evaluated over closed calendar months. A day is considered closed after midnight in the business timezone. The requested date determines the latest eligible closed month-end. If omitted, the current business date is used. Future dates are rejected.

This provides a consistent financial reference date and avoids applying interest prematurely to incomplete periods.

## 2. Pending interest and capitalization

Every unresolved monthly period from the opening month or a verified migration baseline must be evaluated in chronological order.

Eligible interest is capitalized before evaluating the following month. The original calculator determines eligibility, applicable rates and rounding for each evaluation.

This ensures that missed executions do not result in omitted interest payments and that capitalization is applied consistently.

## 3. Monthly idempotency

Each deposit and financial period must be evaluated successfully at most once.

A successfully evaluated period advances the evaluation watermark, even when no monetary credit is produced. The last credited date advances only when interest is effectively credited.

This distinction prevents duplicate interest payments and unnecessary re-evaluation of periods that have already been resolved.

## 4. Financial movement history

The booked balance includes all withdrawals. Recorded withdrawals are assumed to be complete and represented as positive debit amounts.

When evaluating a historical period, withdrawals occurring strictly after its closing date are added back to reconstruct the corresponding historical balance.

Only the calculated interest amount is subsequently credited to the current booked balance.

This prevents withdrawals occurring after a financial period from incorrectly reducing the balance used to calculate interest for that period.

Top-ups, other balance movements and late entries backdated into settled periods are outside the scope of the kata.

## 5. Job scope and duplicate requests

A job covers deposit IDs up to the maximum ID recorded at submission time. This assumes monotonically allocated IDs and no subsequent insertion of lower IDs.

Requests resolving to the same financial cutoff share a durable job and receipt.

This provides a bounded processing scope and prevents repeated or concurrent requests from creating redundant jobs.

## 6. API execution semantics

Interest payment processing is asynchronous. The POST endpoint returns HTTP `202 Accepted` once the job has been durably recorded.

The GET endpoint returns committed financial balances, which may reflect partial progress while a job is being processed.

Resubmitting a request for the same cutoff returns the existing job status.

This avoids coupling HTTP request duration to the number of deposits or outstanding financial periods while ensuring that accepted work survives application restarts.

## 7. Failed periods and recovery

If processing a deposit exhausts its retry budget, subsequent financial periods for that deposit remain blocked until the unresolved period is successfully processed. Other deposits may continue independently.

Explicit recovery reopens the owning job when no other job is processing, preserves its cutoff, unresolved financial period and last error, and establishes a fresh retry budget. Previous attempt counts are retained while the claim exists.

This prevents unresolved financial periods from being silently skipped while allowing unrelated deposits to continue processing.

## 8. Monetary representation

The kata assumes a single currency, with booked monetary amounts stored to two decimal places.

The original calculator's `Double` representation and rounding semantics are preserved through detached calculation inputs. Persisted monetary amounts use decimal representation.

This preserves the supplied calculation behaviour while avoiding unnecessary floating-point arithmetic in the surrounding financial persistence operations.