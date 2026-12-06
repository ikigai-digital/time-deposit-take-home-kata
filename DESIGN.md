# Time Deposit Kata — Design Document

**Version:** 1.0 · **Date:** 2026-12-06 · **Status:** Original implementation plan, updated to reflect the delivered design  
**Scope:** XA Bank time deposit interest application and persistence  
**Source:** [Ikigai Digital — Time Deposit Take-Home Kata](https://github.com/ikigai-digital/time-deposit-take-home-kata)

This revision supersedes the earlier design. It incorporates automatic catch-up, month-end interest periods, historical withdrawal-aware balances, asynchronous processing, lazy batch claiming, a separate claims table, an indexed evaluation watermark, bounded platform-thread workers and optimistic locking at deposit level. This replaces the pre-generated deposit-period task model. Version 0.5 adds decision-to-test traceability, explicit interface contracts, per-table indexes and query drafts, and a test-first implementation plan; it removes speculative missing-history handling from the implementation scope. Version 0.6 expands section 11 with explicit transaction boundaries, worked recovery scenarios and retry semantics. Version 0.7 adds class diagrams aligned with the proposed contracts. Version 0.8 selects Kotlin/JVM on JDK 17 and translates the application port contracts to Kotlin. Version 0.9 simplifies the architecture to three repository interfaces, concrete application services and policies, and explicitly assigns financial processing to TimeDepositService and operational orchestration to InterestPaymentWorker.

Version 1.0 preserves the implementation plan supplied to Codex before production implementation, including its decision register, contracts, diagrams, worked examples and test catalogue. Targeted corrections record the decisions confirmed during implementation: Spring JDBC, simplified packages, explicit recovery, lease renewal, operational instrumentation and continuous batch processing. The original plan and test-first checklist remain identifiable in the Git history.

> **Non-negotiable constraint:** `TimeDepositCalculator.updateBalance` remains completely unchanged. All new policies, orchestration, historical balance resolution, persistence and concurrency mechanisms live outside the original calculator. This document describes the intended product behaviour, not a claim that the original kata already requires every proposed policy.
>
> **Submission note:** [ASSUMPTIONS.md](ASSUMPTIONS.md) is the authoritative record of business assumptions and their justification. The corresponding decision IDs and worked examples are retained here to explain the technical implementation and its original test specification, not to establish a separate set of assumptions. See [SOLUTION.md](SOLUTION.md) for execution instructions and [AI_USAGE.md](AI_USAGE.md) for the development methodology.

## Table of contents

- [1. Requirements and constraints](#1-requirements-and-constraints)
- [2. Design decisions](#2-design-decisions)
- [3. Interest calendar and reference date](#3-interest-calendar-and-reference-date)
- [4. Historical balances and withdrawals](#4-historical-balances-and-withdrawals)
- [5. Catch-up and monthly idempotency](#5-catch-up-and-monthly-idempotency)
- [6. System architecture](#6-system-architecture)
  - [6.4 Class diagram](#64-class-diagram)
- [7. API contract](#7-api-contract)
- [8. Persistence model](#8-persistence-model)
- [9. Worker execution and batching](#9-worker-execution-and-batching)
- [10. Concurrency and transaction boundaries](#10-concurrency-and-transaction-boundaries)
- [11. Retry, recovery and operational visibility](#11-retry-recovery-and-operational-visibility)
- [12. Configuration](#12-configuration)
- [13. Testing strategy](#13-testing-strategy)
- [14. Trade-offs and remaining limitations](#14-trade-offs-and-remaining-limitations)
- [15. Implementation and submission checklist](#15-implementation-and-submission-checklist)

## 1. Requirements and constraints

### 1.1 Upstream assignment requirements

The existing calculation is the reference behaviour. Choose exactly one of the five starter languages; Java is authoritative if language implementations disagree. Kotlin is the selected starter language for this solution; retain the original Kotlin calculator unchanged. The application must expose exactly two business endpoints: retrieve all deposits and update all balances, with an optional date defaulting to today. Swagger/OpenAPI and health endpoints do not count towards this limit.

The application must persist deposits and withdrawals, seed its own data without a seeding endpoint, and return the specified deposit fields and associated withdrawals. It must preserve existing calculation results and demonstrate this with tests containing literal expected values, rather than a second implementation of the formula. A single currency is assumed; invalid-input and exception handling are not mandatory.

The design must support future complexity. SOLID and clean-code practices apply; hexagonal architecture, OpenAPI/Swagger, atomic commits and Testcontainers are preferred. The submission must include `ASSUMPTIONS.md`, `AI_USAGE.md`, tests, Swagger usage instructions and a link to a public fork. The invitation specifies a 48-hour submission window.

### 1.2 Original calculator — immutable boundary

| Plan | Annual rate | Original eligibility, in whole days since opening | Monthly interest on 12,000 when eligible |
| --- | ---: | --- | ---: |
| `basic` | 1% | Age > 30 | 10.00 |
| `student` | 3% | 30 < age < 366 | 30.00 |
| `premium` | 5% | Age > 45 | 50.00 |
| Unknown | — | Never | 0.00 |

The calculator accepts a list of deposits and an as-of date, mutates each balance, and applies one monthly interest amount per eligible invocation. The amount is the input balance multiplied by the annual rate and divided by 12, rounded to two decimal places using the original half-up semantics. A positive unrounded interest amount updates `lastInterestAppliedDate`, even when the rounded credit is zero. The original algorithm does not use this field as an eligibility condition and does not recover missed months itself.

The Java reference uses `new BigDecimal(interest).setScale(2, RoundingMode.HALF_UP)` for interest rounding; retain its actual numeric behaviour, not a supposedly equivalent rewritten expression.

**Implementation constraints:**

- No changes to the calculator's source, method signature, formula, rounding, eligibility or mutation semantics.
- No new overloads or duplicated interest formulas in services, SQL, workers or tests.
- Pass subsets of deposits to the existing list-based method. A subset may contain a single deposit.
- Use detached calculator input objects representing the relevant historical balances. Extract the resulting interest delta rather than overwriting the actual current balance.
- Keep regression tests for direct calculator calls separate from tests of additional business policies.

### 1.3 Scope and compatibility

The supplied calculator defines the financial calculation for one monthly evaluation. The surrounding application is responsible for selecting the correct inputs and financial periods, preventing duplicate credits, coordinating concurrent execution and recovering interrupted work. The monthly schedule, historical input selection, catch-up and idempotency implement the policies recorded in `ASSUMPTIONS.md`; asynchronous execution and additional persistence support their reliable execution. These are explicit interpretations of behaviour left unspecified by the upstream brief. The original calculation remains unchanged for identical inputs.

No new public withdrawal, top-up, job status or scheduling endpoint is introduced. Authentication, external messaging, interest reconciliation and multiple currencies are outside the current exercise unless subsequently required.

## 2. Design decisions

**ID legend:** `B` = business decision; `A` = architecture/technical decision. Numbers are stable identifiers, not priorities. Test IDs in section 13 use a different namespace. The last column identifies the detailed rationale and contract.

| ID | Topic | Selected direction | Details |
| --- | --- | --- | --- |
| B01 | Financial reference date | Optional date defaults to today; past dates supported; future dates rejected | 3.3, 3.4 |
| B02 | Interest frequency | At most one full monthly credit per eligible deposit and calendar month; no proration | 3.1–3.2 |
| B03 | Payment calendar | Calendar month-end; only closed periods payable; cutoff frozen at submission | 3.2–3.4 |
| B04 | Catch-up | Resolve every missing closed period chronologically, including zero-interest periods; capitalise after each credit | 5.1 |
| B05 | Historical balance | Reverse recorded withdrawals strictly after each close for the calculator input; credit only the delta to booked balance | 4.1–4.2 |
| B06 | Idempotency | Deposit + month via contiguous evaluation watermark; global job deduplication by effective cutoff | 5.2, 8.2 |
| B07 | Out-of-order requests | Never reopen resolved periods or skip an unresolved earlier period | 5.3 |
| B08 | Partial processing | Independent deposits succeed or fail independently | 5.3, 10.4 |
| B09 | Plan eligibility | Preserve original 30/45-day waiting periods, Student expiry, rates and rounding; assess at each close; withdrawals do not reset eligibility | 1.2, 3.1 |
| B10 | Movement scope | Seed and supported writers guarantee complete withdrawal-only history; no top-up or late-entry processing in this kata | 4.3–4.4 |
| B11 | Evaluation baseline | Start at opening month or a verified contiguous migration baseline; zero-interest evaluations advance watermark but not last positive payment date | 5.1–5.2 |
| A01 | Execution | Durable async jobs; one active global job; endpoint only enqueues or reuses | 6.1, 7.2, 8.2 |
| A02 | Calculation | Unchanged original calculator called with detached batches grouped by reference date | 1.2, 9.2 |
| A03 | Financial locking | Optimistic version on deposit; all financial writers participate | 10.1, 10.3 |
| A04 | Worker coordination | Short PostgreSQL SKIP LOCKED transactions; separate claims, leases and fencing | 8.3, 10.2, 10.4 |
| A05 | Transactions | One deposit-period settlement; credit, watermark and claim deletion atomic | 9.3, 10.4 |
| A06 | Recovery | Individual rollback, bounded retries, durable failure state, lease recovery and explicit reopening of failed jobs | 11 |
| A07 | Configurability | Operational settings in YAML; financial rules in domain | 12 |
| A08 | Work discovery | Lazy query by evaluation watermark; no eager per-deposit tasks | 8.1, 8.4, 9.1 |
| A09 | Execution stack | Kotlin/JVM (JDK 17), Spring MVC, blocking Spring JDBC, bounded dedicated platform-thread pool; no WebFlux/Reactor | 6.2 |
| A10 | Indexing | Index actual discovery, withdrawal, job and claim query predicates; measure plans | 8.1–8.4 |
| A11 | API contract | Two business endpoints; GET committed balances; async acceptance after durable commit; HTTP 202 | 7 |
| A12 | Calculator boundary | No source, signature or algorithm changes; tests use literal expected amounts | 1.2, 13.2 |
| A13 | Component boundaries | Three repository interfaces; concrete services and policies; financial operations in TimeDepositService, job lifecycle in InterestPaymentJobService, orchestration in InterestPaymentWorker | 6.3–6.4, 8 |

The table is the decision register. Sections 3–5 explain the business decisions rather than introducing independent rules. The closed-period cutoff, HTTP status and controlled movement-history scope remain explicit design interpretations, not verified upstream requirements.

## 3. Interest calendar and reference date

### 3.1 Waiting period is not payment frequency

Interpret the original 30-day and 45-day thresholds as initial waiting periods. They are checked against the **financial reference date** for each monthly calculation, not the physical execution date. The application does not reinterpret or modify these eligibility rules.

A deposit receives a full monthly amount when eligible at the applicable close. Do not prorate interest or restart the waiting period after a withdrawal. The student plan stops earning after day 365, even during catch-up. Do not use the deposit's age today to decide eligibility for an earlier month.

### 3.2 Why calendar months?

A fixed 30-day interval does not align with twelve periods in a calendar year. Calculating the next payment as `lastInterestAppliedDate.plusMonths(1)` can drift after shorter months or delayed operations. An opening-date anniversary schedule gives every account a different calendar, which complicates a bank-wide monthly run.

We choose calendar month-end as the common financial reference date. For example, a deposit opened on 10 January 2026 is 21 days old on 31 January, 49 on 28 February and 80 on 31 March. January is ineligible for all three plans; February and March are eligible under their original rules, assuming otherwise valid inputs.

### 3.3 Financial date versus execution date

- **Financial period:** the calendar month being remunerated (e.g. February 2026).
- **Financial reference date:** its last calendar day (28 February 2026).
- **Execution timestamp:** when the worker actually credits the interest (e.g. 3 March 2026).
- **Request date:** the caller's requested upper bound on the financial periods to process.

Month-end balance means the balance after all financial movements effective on that date. A withdrawal on 28 February is included in February; one on 1 March is not. Workers must only settle a month once that day has closed in the business timezone.

### 3.4 Date parameter and closed-period cutoff

The selected closed-period policy makes the default-to-today requirement useful on any day without paying an unfinished month. It supersedes the earlier proposal to reject or no-op every non-month-end request.

1. Resolve the requested date once, using an injected clock and the business timezone; use today if omitted.
2. Reject a requested date after today (`400 Bad Request`).
3. Determine the latest month-end on or before that date which has actually closed. With date-only financial movements, a simple conservative convention is that the current day has not yet closed.
4. Persist the resolved cutoff in the job. Do not change it during retries, even if execution crosses into another month.
5. Process all eligible unpaid periods up to that cutoff, inclusive.

| Request date | Actual execution date | Latest payable period |
| --- | --- | --- |
| 15 April 2026 | 15 April 2026 | March 2026 |
| 30 April 2026 | 1 May 2026 | April 2026 |
| 30 April 2026 | 30 April 2026, before close | March 2026 |
| 28 February 2026 | 3 March 2026 | February 2026 |
| Omitted | 3 March 2026 | February 2026 |
| 30 April 2026 | 15 April 2026 | Rejected: future date |

The parameter still defaults to today; we explicitly derive a completed-period cutoff from it. An alternative is to require an explicit closed month-end date, but then most requests with an omitted date would do no work.

## 4. Historical balances and withdrawals

### 4.1 Balance semantics

`balance` is the current booked balance, inclusive of all already-posted financial movements. A withdrawal record is a historical debit, not an instruction to debit the account again.

If all movements after a historical reference date consist of recorded withdrawals, the balance can be reconstructed as:

```text
referenceBalance = currentBookedBalance
                 + sum(withdrawals with effective date > referenceDate)
```

A withdrawal on the reference date is already included in that month's closing balance; only strictly later withdrawals are reversed. Use positive withdrawal amounts. Add an index covering deposit ID and withdrawal date.

For example, the current balance is 8,000 and a withdrawal of 1,000 occurred in March. When settling February, the reference balance is 9,000. For an eligible Basic deposit the original calculator returns a reference balance of 9,007.50. The delta is 7.50, so the **new booked balance is 8,007.50**, not 9,007.50.

### 4.2 Historical balance calculation during catch-up

Assume an eligible Basic deposit has 12,000 after January settlement, with these already-booked withdrawals:

| Date | Withdrawal |
| --- | ---: |
| 15 February | 1,000.00 |
| 10 March | 2,000.00 |
| 12 April | 500.00 |

The current booked balance is 8,500. With no other movements and an April month-end cutoff, settlement proceeds in this order:

| Period | Booked balance before settlement | Reverse later withdrawals | Reference balance | Interest | Booked balance after settlement |
| --- | ---: | ---: | ---: | ---: | ---: |
| February | 8,500.00 | 2,500.00 | 11,000.00 | 9.17 | 8,509.17 |
| March | 8,509.17 | 500.00 | 9,009.17 | 7.51 | 8,516.68 |
| April | 8,516.68 | 0.00 | 8,516.68 | 7.10 | 8,523.78 |

**Total catch-up interest: 23.78.** February's interest becomes part of the capital remunerated in March, and March's becomes part of April's. There is no second debit for any withdrawal.

### 4.3 Supported movement history (B10)

For this kata, the seed data and supported balance writers must satisfy a withdrawal-only movement contract: all debits are recorded, and no capital top-ups or other unrecorded balance adjustments occur in the intervals being reconstructed. Earlier interest is settled chronologically by this service. This is a scope assumption, not a claim that real time deposits cannot accept top-ups.

The given schema cannot reconstruct an unrecorded top-up. Do not invent a `HISTORY_UNAVAILABLE` status, a history-completeness flag, a validation subsystem or a public API for this hypothetical case: there is no reliable input with which to detect it. If top-ups or other movements become a requirement, add authoritative dated movement history before extending historical reconstruction. Record this limitation in `ASSUMPTIONS.md`.

### 4.4 Normal withdrawals and late entries

A normal withdrawal after the month-end payment affects subsequent periods only. It is not a reconciliation problem. The special case is a movement posted after settlement but backdated to a settled period. Supporting such movements requires an adjustment policy or ledger reconciliation; neither is in scope. Assume financial movements are not backdated into closed, settled periods. The kata does not expose a withdrawal or top-up execution endpoint.

## 5. Catch-up and monthly idempotency

### 5.1 Automatic catch-up is a selected business rule

A request in April after the last January payment must recover February and March, plus April if April has closed and is within the requested cutoff. Do not make the customer's remuneration depend on how often the API was invoked.

Example with 12,000 booked after January, an eligible Basic plan and no withdrawals:

| Period | Interest | Booked balance |
| --- | ---: | ---: |
| February | 10.00 | 12,010.00 |
| March | 10.01 | 12,020.01 |
| April | 10.02 | 12,030.03 |

Start from the earliest unresolved month-end on or after opening. Seed or migrate `last_interest_evaluated_period` only from a known contiguous resolved history. If a migrated last paid date is used as the baseline, the data contract must guarantee that every preceding period was resolved; otherwise reconciliation is required.

Evaluate the original calculator for each period, including initially ineligible periods and student expiry. A zero-credit outcome advances the evaluation watermark, but not the persisted `lastInterestAppliedDate`. The application reserves the persisted date for actual monetary credits, independently of the original calculator's mutation of its detached input for positive unrounded interest (CAL-11).

### 5.2 Monthly idempotency through a contiguous watermark

`last_interest_evaluated_period` is the latest **contiguously resolved** calendar month-end, including periods with no credit. A new deposit may start with NULL, interpreted as no period evaluated. A period is runnable only if it is the next unresolved month-end and is within the job cutoff. Never advance the watermark over a failed or missing period.

The logical payment identity is deposit ID + month. The atomic versioned update of the expected prior watermark and balance enforces that identity without pre-generating a row for every deposit-period. Repeated or overlapping jobs cannot credit an already resolved month. A global unique job cutoff deduplicates submissions; a separate HTTP `Idempotency-Key` is unnecessary for the financial invariant.

This watermark is sufficient for forward-only settlement with contiguous history; it is not an immutable payment audit ledger. If detailed historical audit or correction is required, introduce a separate settlement ledger with a unique deposit-period key. Claims are operational reservations, not payment records.

### 5.3 Out-of-order and partial processing

- January is paid; an April request causes workers to discover and resolve February, March and April in order.
- A February request while April work is pending can reuse the same underlying settlement progress; it cannot create a duplicate credit.
- Once April has been correctly settled, a subsequent February request does not reopen February or roll back the latest date.
- If February is unresolved due to a retry or permanent processing failure, March and April cannot overtake it for that deposit.
- Other deposits continue independently. A financial conflict, ineligible plan or permanent failure in one deposit must not prevent unrelated deposits from being processed.

This replaces the earlier rule that simply rejected every older request with a global `409`. No catch-up gap may be silently skipped to settle a later month.

## 6. System architecture

Use pragmatic hexagonal architecture: keep financial logic independent of REST, SQL and scheduling, but introduce interfaces only where they define meaningful persistence boundaries. The selected stack remains Kotlin/JVM (JDK 17), Spring MVC, blocking Spring JDBC, PostgreSQL and a bounded dedicated platform-thread pool.

```mermaid
flowchart TD
    Client --> API[TimeDepositController]
    API --> S[TimeDepositService]
    API --> J[InterestPaymentJobService]
    W[InterestPaymentWorker] --> J
    W --> C[DepositClaimRepository]
    W --> S
    J --> JR[InterestJobRepository]
    J --> P[InterestPeriodPolicy]
    S --> P
    S --> H[HistoricalBalanceResolver]
    S --> A[CalculatorAdapter]
    A --> L[Unchanged TimeDepositCalculator]
    S --> R[TimeDepositRepository]
    S --> C
    JR --> Jobs[(interest_payment_jobs)]
    C --> Claims[(interest_payment_claims)]
    C -. discovery and short row locks .-> DB[(time_deposits)]
    R --> DB
    R --> WD[(withdrawals)]
```

| Component | Responsibility |
| --- | --- |
| `TimeDepositController` | Expose the two REST endpoints; delegate retrieval and job submission. |
| `TimeDepositService` | Retrieve deposits, prepare financial snapshots, resolve historical balances and periods, calculate batches, settle individual results atomically. Own the financial operations, not just reads. |
| `InterestPaymentJobService` | Resolve requested date and cutoff, submit/reuse durable jobs, coordinate activation and completion. |
| `InterestPaymentWorker` | Poll on the bounded executor, claim batches, delegate financial work to TimeDepositService, schedule retries and request job finalisation. No direct access to the financial repository or calculator. |
| `InterestPeriodPolicy` | Concrete calendar and contiguous-period policy. |
| `HistoricalBalanceResolver` | Concrete withdrawal-aware historical balance calculation. |
| `CalculatorAdapter` | Prepare detached legacy inputs and extract interest deltas; delegate to the unchanged calculator. |
| Repository implementations | Execute SQL, implement the persistence contracts and participate in the appropriate transactions. |

### 6.1 Why asynchronous and lazy?

A monthly job may cover millions of accounts (a design assumption, not an assignment SLA). The HTTP request inserts or reuses one job and captures the maximum deposit ID through the primary key; it does not enumerate deposits or create millions of tasks. Workers discover candidates directly from the indexed deposit table as capacity becomes available. The separate claims table contains only reservations and unresolved retry/failure state, not a pre-generated task ledger. A relational database is sufficient initially; no broker is required. A synchronous implementation could be simpler for a small dataset, but would couple request duration to workload and require a separate strategy for interrupted processing. Durable asynchronous jobs were selected to decouple acceptance from settlement and make recovery explicit.

### 6.2 Why Spring MVC rather than WebFlux?
Use ordinary Kotlin functions and blocking Spring MVC/JDBC transactions; neither coroutines nor reactive programming are required. The Kotlin Spring compiler plugin supports Spring proxies. The final persistence implementation uses `NamedParameterJdbcTemplate` and explicit row mapping directly into application/domain models, without JPA entities or Spring Data repository interfaces. The initial JPA implementation was replaced because the workload relies on explicit PostgreSQL SQL rather than ORM lifecycle management. The three repository contracts and transaction boundaries were preserved.

The REST endpoint performs a short blocking database transaction. Worker I/O is blocking Spring JDBC and the arithmetic is cheap. A fixed-size executor processes many batches over time: there is no thread per deposit. Java 17 does not provide production virtual threads. WebFlux with blocking JDBC would still need offloading; a fully reactive alternative would require R2DBC and reactive transactions. Neither is justified by the current workload. Use a dedicated bounded executor, not the HTTP pool or an unbounded queue. Limit concurrent DB transactions to available connection-pool capacity, reserving capacity for API traffic and other writers. Do not claim a batch until a worker has capacity to process it. Benchmark before tuning.

### 6.3 Kotlin contracts and responsibilities

Use three repository interfaces and concrete application services and policies. Do not introduce inbound use-case interfaces, separate read/write/snapshot ports, or interfaces for pure policies without a concrete need. The original calculator and its input types remain untouched. Contracts below are design-level Kotlin signatures, updated to reflect the implemented repository boundaries. They are illustrative rather than standalone compilable code. Use immutable snapshots and commands, nullable types, `LocalDate`, `UUID` and `BigDecimal` as appropriate.

#### Repository ownership

| Repository | Tables owned (writes) | Tables read | Responsibility |
| --- | --- | --- | --- |
| `TimeDepositRepository` | `time_deposits`, `withdrawals` (future movement writers only for withdrawals) | `time_deposits`, `withdrawals` | Financial state, retrieval, coherent snapshots, optimistic settlement. |
| `InterestJobRepository` | `interest_payment_jobs` | `interest_payment_jobs`, `time_deposits`, `interest_payment_claims` as needed for completion/scope checks | Job submission, activation and finalisation. |
| `DepositClaimRepository` | `interest_payment_claims` | `interest_payment_claims`, `time_deposits`, `interest_payment_jobs` | Lazy discovery, short discovery row locks, leases, fencing, retry and release. Never changes financial state. |
There is no standalone WithdrawalRepository: withdrawals belong to the deposit aggregate and are read in its context. Cross-table reads do not imply shared write ownership. The claim repository may lock deposit rows briefly during discovery without changing their balance or version. See section 8 for table definitions, indexes and SQL.

```kotlin
interface TimeDepositRepository {
    fun findAllWithWithdrawals(): List<TimeDepositView>
    fun loadForClaims(claims: List<DepositClaim>): List<DepositSnapshot>
    fun updateFinancialState(command: SettlementCommand): Boolean
}

interface InterestJobRepository {
    fun insertOrGet(request: JobRequest): JobReceipt
    fun activateOrGetActive(): InterestJob?
    fun requestRecovery(jobId: UUID): Boolean
    fun tryFinalize(jobId: UUID)
}

interface DepositClaimRepository {
    fun claimBatch(jobId: UUID, limit: Int, workerId: String): List<DepositClaim>
    fun renew(claim: ClaimIdentity): Boolean
    fun renewActive(tokens: Set<UUID>): Set<UUID>
    fun lockAndValidate(claim: ClaimIdentity): Boolean
    fun release(claim: ClaimIdentity): Boolean
    fun scheduleRetry(claim: ClaimIdentity, retry: RetryDetails): Boolean
    fun markFailed(claim: ClaimIdentity, reason: String): Boolean
    fun resetFailedClaims(jobId: UUID): Int
}
```

`updateFinancialState` performs a conditional update using the expected version and previous evaluation watermark, returning false on mismatch. `lockAndValidate` locks the claim row and checks its token, ownership, period and lease; `release` deletes only the matching claim. Both participate in the same settlement transaction as the financial update. A false result must cause rollback if any write has already occurred. Repository methods do not independently commit within that transaction.

#### Concrete service and policy API

The following signatures are illustrative members of concrete classes (method bodies omitted for readability, not intended as compilable Kotlin).

| Class | Key methods |
| --- | --- |
| `TimeDepositService` | `findAll(): List<TimeDepositView>`; `processInterestBatch(batch: List<DepositClaim>, cutoff: LocalDate, ownsClaim: (ClaimIdentity) -> Boolean = { true }): List<ProcessingResult>` |
| `InterestPaymentJobService` | `submit(requestedDate: LocalDate?): JobReceipt`; `activateOrGetActive(): InterestJob?`; `requestRecovery(jobId: UUID): Boolean`; `tryFinalize(jobId: UUID)` |
| `InterestPaymentWorker` | `tick()` — one bounded batch for deterministic tests; scheduled execution immediately drains available work (section 9) |
| `InterestPeriodPolicy` | `closedCutoff(requested: LocalDate, today: LocalDate): LocalDate?`; `nextPeriod(deposit: DepositSnapshot, cutoff: LocalDate): LocalDate?` |
| `HistoricalBalanceResolver` | `resolve(deposit: DepositSnapshot, referenceDate: LocalDate): BigDecimal` |
| `CalculatorAdapter` | `calculate(batch: List<PreparedDeposit>, referenceDate: LocalDate): List<CalculatedInterest>` |

| Contract / type | Semantics |
| --- | --- |
| `JobRequest`, `JobReceipt`, `InterestJob` | Requested date, fixed cutoff, stable job ID and durable status; empty cutoff yields no work (section 3.4). |
| `DepositClaim`, `ClaimIdentity` | Deposit ID, job ID, period, owner/token and lease. |
| `DepositSnapshot` | Booked balance, plan, opening date, last positive credit, watermark, version and relevant recorded withdrawals; coherent read snapshot. |
| `PreparedDeposit` | Detached starter input, original historical balance and claim/snapshot identity; never a managed entity. |
| `CalculatedInterest` | Deposit identity and delta extracted from original calculator output; no alternative formula. |
| `SettlementCommand` | Claim identity, expected version and watermark, reference date, interest delta. |
| `SettlementOutcome`, `ProcessingResult` | Per-claim outcome: settled (including zero credit), stale version, stale claim, already resolved or technical failure. Carry enough information for the worker to schedule only valid retries. |
| `RetryDetails` | Attempt count, retry delay and sanitised reason. PostgreSQL computes the next attempt timestamp from its own clock. |
| `TimeDepositView` | Required retrieval fields plus withdrawals; no operational internals required. |

**Transaction ownership:** TimeDepositService loads coherent snapshots, calculates outside a write transaction and uses one transaction per deposit-period for claim validation, conditional financial update and claim release. It may use `TransactionTemplate` to avoid Spring self-invocation issues without adding another service. InterestPaymentJobService owns the submission and lifecycle transaction boundaries. The worker claims and reschedules in short independent transactions; it does not wrap the entire batch in `@Transactional`. A failed settlement is rolled back before returning a retryable result. Claim acquisition and finalisation must coordinate as specified in sections 8–11. Inject `java.time.Clock` and operational properties rather than inventing additional interfaces.

### 6.4 Class diagrams

The architecture has three persistence interfaces, three concrete PostgreSQL implementations, two application services, a worker, a controller and three concrete calculation/policy collaborators. The existing calculator is not part of the new implementation.

```mermaid
classDiagram
    direction TB
    class TimeDepositController
    class TimeDepositService
    class InterestPaymentJobService
    class InterestPaymentWorker
    class TimeDepositRepository {
        <<interface>>
    }
    class InterestJobRepository {
        <<interface>>
    }
    class DepositClaimRepository {
        <<interface>>
    }
    class InterestPeriodPolicy
    class HistoricalBalanceResolver
    class CalculatorAdapter
    class TimeDepositCalculator {
        <<legacy>>
    }
    class PostgresTimeDepositRepository
    class PostgresInterestJobRepository
    class PostgresDepositClaimRepository

    TimeDepositController --> TimeDepositService
    TimeDepositController --> InterestPaymentJobService
    InterestPaymentWorker --> InterestPaymentJobService
    InterestPaymentWorker --> TimeDepositService
    InterestPaymentWorker --> DepositClaimRepository
    InterestPaymentJobService --> InterestJobRepository
    InterestPaymentJobService --> InterestPeriodPolicy
    TimeDepositService --> TimeDepositRepository
    TimeDepositService --> DepositClaimRepository : validate and release
    TimeDepositService --> InterestPeriodPolicy
    TimeDepositService --> HistoricalBalanceResolver
    TimeDepositService --> CalculatorAdapter
    CalculatorAdapter --> TimeDepositCalculator : unchanged
    PostgresTimeDepositRepository ..|> TimeDepositRepository
    PostgresInterestJobRepository ..|> InterestJobRepository
    PostgresInterestJobRepository --> DepositClaimRepository : recovery reset
    PostgresDepositClaimRepository ..|> DepositClaimRepository
    note for PostgresTimeDepositRepository "time_deposits, withdrawals"
    note for PostgresInterestJobRepository "interest_payment_jobs"
    note for PostgresDepositClaimRepository "interest_payment_claims"
```

The financial and operational records are shown separately to keep the architecture diagram readable. Associations by ID are logical references, mapped explicitly through JDBC. The adapter maps to detached legacy types without modifying them.

```mermaid
classDiagram
    direction LR
    class TimeDeposit {
        id
        planType
        balance
        openedDate
        lastInterestAppliedDate
        lastInterestEvaluatedPeriod
        version
    }
    class Withdrawal {
        id
        timeDepositId
        amount
        date
    }
    class InterestJob {
        id
        requestedReferenceDate
        cutoffDate
        status
        createdAt
        completedAt
    }
    class DepositClaim {
        timeDepositId
        jobId
        interestPeriod
        claimToken
        leaseUntil
        attempts
        nextAttemptAt
        status
    }
    TimeDeposit "1" --> "0..*" Withdrawal : recorded movements
    InterestJob "1" --> "0..*" DepositClaim : lazy reservations
    DepositClaim "0..1" --> "1" TimeDeposit : deposit ID
```

The worker delegates financial processing; it neither calculates interest nor writes directly to `time_deposits`. The financial service uses the claim repository only where necessary to enforce the atomic settlement invariant. Avoid adding service wrappers around repositories solely for symmetry.

The delivered package layout uses `controller`, `service`, `worker`, `domain`, `repository`, `repository.postgres`, `configuration` and `observability` directly under `org.ikigaidigital`. SQL and row mapping reside in the three PostgreSQL implementations. The original kata classes remain in their original package. This reduces navigation and infrastructure indirection while preserving the original dependency boundaries.

## 7. API contract

Exactly two business endpoints. The paths and response schemas below are those selected for the implementation.

### 7.1 Retrieve deposits

```http
GET /time-deposits
```

Return `200 OK`, a list including all required fields and associated withdrawals. Use an empty list for no deposits and `withdrawals: []` for no movements. This endpoint returns committed booked balances; during a running batch, some deposits may already be settled and others still pending. It is not a global month-end snapshot or job-status API.

```json
[
  {
    "id": 25,
    "planType": "basic",
    "balance": 8007.50,
    "openedDate": "2025-01-01",
    "lastInterestAppliedDate": "2026-02-28",
    "withdrawals": [
      {"id": 42, "amount": 1000.00, "date": "2026-03-15"}
    ]
  }
]
```

### 7.2 Submit balance update

```http
POST /time-deposits/update-balances?date=2026-04-30
```

The request resolves the financial cutoff, creates or reuses a durable job, commits and responds without waiting for calculation or financial settlement. A failure to durably enqueue must not produce a success response.

The endpoint returns `202 Accepted` after durable submission or reuse of the job. This acknowledges acceptance, not completion of interest settlement.

```json
{
  "operationId": "8c2f4d91-3f74-46d4-92e1-1623922ee2be",
  "requestedReferenceDate": "2026-04-30",
  "effectiveCutoffDate": "2026-04-30",
  "status": "PENDING"
}
```

This example assumes the request occurs after the April close. For a repeated cutoff, return the existing job identifier and its known status rather than creating duplicate work. A job with terminal failed claims can be reopened through the internal recovery service (section 11.7). An invalid/future date returns `400`; a persistence failure returns a suitable server error. Per-deposit conflicts and failures happen after acceptance and are not represented as a global HTTP `409`.

### 7.3 Observability under the two-endpoint constraint

A real asynchronous API should normally offer an operation status resource, but a third business endpoint would violate the kata constraint. Do not add it here. Repeated submissions for the same cutoff may expose the existing job state in the response; internal structured logs, metrics and job/claim records provide operational visibility. The retrieval endpoint shows committed deposit balances only. This limited client-facing tracking contract is documented in Swagger. The optional operational metrics endpoint (`/actuator/prometheus`) is not a business operation. Prometheus, Grafana and PostgreSQL Exporter are not required to run the application.

## 8. Persistence model

### 8.1 Deposits and withdrawals

**Write owner:** `TimeDepositRepository` (financial aggregate; withdrawal writes are outside the current API).

| Table | Columns |
| --- | --- |
| `time_deposits` | `id` integer PK; `plan_type` required string; `opened_date` required date; `last_interest_applied_date` nullable date; `balance` required decimal; `version` required bigint; **`last_interest_evaluated_period` nullable DATE** |
| `withdrawals` | `id` integer PK; `time_deposit_id` required FK; `amount` required decimal; `date` required date |

The version and evaluation watermark are extensions. The watermark represents a calendar month-end, including zero-interest results; never use the last positive payment date to discover unresolved work. Use decimal storage and retain the original calculator's numeric semantics. Neither operational field needs to appear in the required retrieval response.

**Indexes:** deposit primary key, `idx_deposits_evaluation` on the evaluation watermark plus ID; withdrawal primary key and `idx_withdrawals_deposit_date` on `(time_deposit_id, date)`. The latter also covers the withdrawal FK. DDL and lookup drafts: section 8.4; discovery: section 10.2.

### 8.2 Global jobs

**Write owner:** `InterestJobRepository`.

| Column | Purpose |
| --- | --- |
| `id` | UUID primary key |
| `requested_reference_date` | Resolved supplied date (or today) |
| `cutoff_date` | Immutable effective closed month-end; nullable for an empty cutoff |
| `status` | PENDING, PROCESSING, COMPLETED, COMPLETED_WITH_FAILURES, FAILED |
| `created_at`, `completed_at` | Operational timestamps |
| `scope_max_deposit_id` | Optional stable high-water ID captured at acceptance |

Use a unique index on `cutoff_date` with `NULLS NOT DISTINCT` for the single global scope, including the empty-cutoff case. A high-water ID assumes monotonically allocated IDs and no late insertion of lower IDs; otherwise define stable membership explicitly. The kata has no account creation endpoint. For simplicity, process one active global job at a time (multiple workers may cooperate on it); later jobs queue durably. A short transaction-level PostgreSQL advisory lock coordinates activation, recovery and finalisation; the partial unique index enforces the rule across instances. Older cutoffs can complete as no-ops if a newer job has already resolved their periods. Never hold a job-row lock throughout execution.

**Indexes:** PK, unique cutoff, partial pending-job index ordered by creation time and ID, and a partial unique active-job index enforcing one PROCESSING row across instances. See section 8.4 for DDL and activation SQL.

### 8.3 Separate deposit claims

**Write owner:** `DepositClaimRepository`; discovery also reads and briefly locks candidate deposit rows.

| Column | Purpose |
| --- | --- |
| `time_deposit_id` | PK and FK; at most one claim per deposit across jobs |
| `job_id` | Job currently owning the reservation |
| `interest_period` | Next unresolved month-end being attempted |
| `status` | CLAIMED, RETRY_PENDING, FAILED |
| `claim_token` | Unique fencing token, rotated on every acquisition |
| `claimed_by`, `lease_until` | Worker identity and lease expiry |
| `attempts`, `previous_attempts`, `next_attempt_at` | Durable retry metadata for this period, including accumulated attempts across explicit recovery |
| `last_error` | Sanitised diagnostic information |

Create claims lazily when work is selected. On successful settlement (including no-interest), delete the claim in the same transaction that advances the watermark. Subsequent discovery may reserve that deposit for its next period. Keep retry and failed claims until recovered, never silently delete a failure to bypass the retry limit. No pre-populated `interest_payment_tasks` table is needed. Claims do not replace the version or evaluation watermark. A separate table avoids mixing operational reservations with financial data and avoids bumping aggregate versions just to claim work.

**Indexes:** deposit PK supports the discovery anti-join; job/status index covers the job FK and completion checks; retry and expiry indexes support bounded recovery. See section 8.4.

### 8.4 Indexes and query shape

The primary work-selection index is on **`last_interest_evaluated_period`**, not `last_interest_applied_date`. An illustrative PostgreSQL implementation uses a consistent non-null sort/search key for unevaluated deposits:

```sql
CREATE INDEX idx_deposits_evaluation
    ON time_deposits ((COALESCE(last_interest_evaluated_period, DATE '-infinity')), id);
CREATE INDEX idx_withdrawals_deposit_date
    ON withdrawals (time_deposit_id, date);
CREATE INDEX idx_claims_retry
    ON interest_payment_claims (status, next_attempt_at, time_deposit_id);
CREATE INDEX idx_claims_expiry
    ON interest_payment_claims (lease_until)
    WHERE status = 'CLAIMED';
CREATE INDEX idx_claims_job
    ON interest_payment_claims (job_id, status);
CREATE UNIQUE INDEX uq_jobs_cutoff ON interest_payment_jobs (cutoff_date) NULLS NOT DISTINCT;
CREATE INDEX idx_jobs_pending ON interest_payment_jobs (created_at, id)
    WHERE status = 'PENDING';
CREATE UNIQUE INDEX uq_jobs_single_active ON interest_payment_jobs ((1))
    WHERE status = 'PROCESSING';
```

The expression index matches the candidate query in section 10; `-infinity` is a PostgreSQL-specific SQL sentinel, not an application date. Alternatively use a non-null initial watermark with explicit baseline semantics or separate NULL/range queries and a plain `(last_interest_evaluated_period, id)` index. Do not add a redundant last-payment index unless a different query needs it. Index foreign keys and uniqueness constraints as appropriate; measure with `EXPLAIN (ANALYZE, BUFFERS)` on representative data. A large fraction of unresolved rows may legitimately favour a sequential scan. Avoid OFFSET pagination over a changing candidate set; each iteration discovers available work anew.

### 8.5 Main query drafts

PostgreSQL examples; adapt names and bind parameters in the persistence adapter. Primary keys and foreign keys are defined by migrations. Do not duplicate indexes automatically created by unique constraints.

**Job submission (constant work relative to deposit count):** insert one job and reuse the unique cutoff on conflict. Capture the optional stable maximum ID using the deposit PK (`ORDER BY id DESC LIMIT 1`), not a full deposit scan. Handle an empty database explicitly. No eager claim materialisation.

```sql
INSERT INTO interest_payment_jobs
    (id, requested_reference_date, cutoff_date, status, created_at, scope_max_deposit_id)
VALUES (:id, :requested, :cutoff, 'PENDING', CURRENT_TIMESTAMP, :max_id)
ON CONFLICT (cutoff_date) DO NOTHING
RETURNING id, status;
-- If no row returned, issue a separate statement at READ COMMITTED:
SELECT id, status FROM interest_payment_jobs WHERE cutoff_date IS NOT DISTINCT FROM :cutoff;
```

**Job activation:** first obtain a short database coordinator lock (e.g. a fixed PostgreSQL transaction advisory lock, shared by activation/finalisation). Return the existing active job if present; otherwise claim the oldest pending job. The partial unique index is a database-enforced safety net; on a uniqueness race, roll back and reload in a fresh transaction. No locks remain held during calculation.

```sql
SELECT pg_advisory_xact_lock(:coordinator_key);
SELECT id, cutoff_date, scope_max_deposit_id
FROM interest_payment_jobs WHERE status = 'PROCESSING';
-- Only when no active job exists:
WITH candidate AS (
    SELECT id FROM interest_payment_jobs
    WHERE status = 'PENDING'
    ORDER BY created_at, id LIMIT 1
    FOR UPDATE SKIP LOCKED
)
UPDATE interest_payment_jobs j SET status = 'PROCESSING'
FROM candidate c WHERE j.id = c.id
RETURNING j.*;
```

**Batch discovery:** use the indexed range predicate and claim anti-join in section 10.2, never OFFSET. For bounded work, claim at most the configured limit and read only actual inserted claims. Retry/expiry queries are separate so their indexes can be used effectively:

```sql
SELECT * FROM interest_payment_claims
WHERE job_id = :job_id AND status = 'RETRY_PENDING'
  AND next_attempt_at <= CURRENT_TIMESTAMP
ORDER BY next_attempt_at, time_deposit_id
LIMIT :limit FOR UPDATE SKIP LOCKED;

SELECT * FROM interest_payment_claims
WHERE job_id = :job_id AND status = 'CLAIMED'
  AND lease_until <= CURRENT_TIMESTAMP
ORDER BY lease_until, time_deposit_id
LIMIT :limit FOR UPDATE SKIP LOCKED;
```

Rotate token and lease within that transaction; do not claim more than remaining batch capacity. Explicit recovery reopens the owning job and resets its failed claims (section 11.7); ordinary discovery must not bypass them.

**Historical inputs:** read snapshots and movements in one consistent read transaction (e.g. PostgreSQL REPEATABLE READ). Avoid N+1 queries; bind the deposit IDs and earliest relevant reference date for the batch, then group and filter in memory by each deposit's reference date.

```sql
SELECT * FROM time_deposits WHERE id IN (:deposit_ids);
SELECT time_deposit_id, amount, date FROM withdrawals
WHERE time_deposit_id IN (:deposit_ids) AND date > :earliest_reference
ORDER BY time_deposit_id, date;
```

**Job completion:** under the coordinator lock, prevent new claims for the job during finalisation (claim acquisition must also coordinate with this gate, e.g. shared transaction advisory locks for discovery and exclusive locks for finalisation). Use one coherent snapshot after acquiring the gate. First use indexed existence checks, not per-deposit counters or full-table counts on each settlement:

```sql
SELECT EXISTS (
    SELECT 1 FROM time_deposits d
    WHERE COALESCE(d.last_interest_evaluated_period, DATE '-infinity') < :cutoff
      AND d.opened_date <= :cutoff AND d.id <= :scope_max_id
) AS unresolved;

SELECT EXISTS (
    SELECT 1 FROM interest_payment_claims
    WHERE job_id = :job_id AND status IN ('CLAIMED', 'RETRY_PENDING')
) AS active_work;
```

If unresolved work remains and no active claims exist, check whether any unresolved in-scope deposit lacks a terminal failed claim (including claims retained from earlier jobs). Such a deposit still requires processing; only when all unresolved deposits have terminal failures may the job finish `COMPLETED_WITH_FAILURES`. Settlement updates and claim deletion must be atomic, so a coherent snapshot cannot mistake an in-flight settlement for completed work. Run finalisation periodically or when discovery is empty, not for each deposit. Evaluate actual query plans on representative PostgreSQL fixtures; these are drafts, not benchmark results.

## 9. Worker execution and batching

### 9.1 Lazy discovery and chronological dependencies

Workers cooperate on the active job and discover deposits whose watermark precedes its cutoff and whose opening date is at or before that cutoff. A NULL watermark starts at the month-end of opening; otherwise start at the following month-end. Only one next period per deposit can be claimed. A failed February therefore prevents March and April for that deposit, but never blocks other deposits. Ineligible or rounded-zero months still advance the watermark after the unchanged calculator is invoked. This prevents infinite reselection of young accounts and expired Student accounts.

### 9.2 Claim and calculate a batch

The InterestPaymentWorker performs step 1 and delegates steps 2–5 to TimeDepositService. It handles retry scheduling and subsequent discovery in step 6 based on individual processing outcomes.

1. Claim up to the configured batch size in a short transaction (section 10); commit leases before calculation.
2. Load each deposit, version, watermark and withdrawal history consistently (one coherent read snapshot per deposit or batch). Derive the claimed period from that watermark; revalidate if it changed.
3. Prepare detached calculator inputs with the reconstructed historical balance. Retain the original input balance and expected aggregate version.
4. Group by financial reference date; invoke the unchanged list-based calculator once per group. Extract the interest delta from each mutated output, not a rewritten interest formula.
5. Settle each result in its own transaction. A positive delta updates current booked balance and last positive payment date. Every successfully evaluated period advances the watermark, including zero interest.
6. Retry only failed claims from fresh inputs. Discover further periods lazily as earlier ones commit.

```text
for date, group in groupByReferenceDate(claimBatch(job, batchSize)):
    prepared = prepareDetachedCalculatorInputs(group)
    originalCalculator.updateBalance(prepared.inputs, date)
    for result in prepared.extractInterestDeltas():
        settleIndividually(result.claim, result.delta, result.expectedVersion)
```

A's February, B's March and C's April can be processed independently. A's March must wait until A's February commits. Keep calculator inputs detached from booked financial state: its mutation must never persist the reconstructed historical balance.

### 9.3 Calculation batches are not transaction batches

If two out of 100 calculated deposits conflict, commit the 98 valid results and retry only the two conflicting ones. The original method supports subsets without modification; regression-test whole-list versus partitioned invocations. Batch size limits work and memory per worker, not the number of financial writes in a single transaction.

### 9.4 Continuous batch processing

The initial scheduler used a fixed delay after every batch, even when more work was immediately available. Runtime measurements showed full batches but underutilised workers. The final worker schedules the next poll immediately after a successfully processed batch; the configured polling interval is applied only when no claimable work is available or a polling failure occurs. The single-batch `tick()` remains available for deterministic tests. Bounded concurrency, lease renewal and settlement transaction boundaries are unchanged.

Local Grafana observations indicated a reduction in job duration from approximately 180 seconds to 75 seconds and sustained processing throughput increasing from roughly 500–650 to 1,200–1,500 evaluated periods per second. These are preliminary measurements on comparable, but not proven identical, local workloads (approximately 101,000 and 102,000 evaluated periods). They are not a production SLA or evidence of linear scalability. Further SQL consolidation and changes to transaction granularity were deferred because the potential improvement did not justify the financial consistency regression risk for this assignment.

## 10. Concurrency and transaction boundaries

### 10.1 Two independent locking mechanisms

| Resource | Mechanism | Reason |
| --- | --- | --- |
| Claim discovery | Short pessimistic row locks and persistent reservation | Disjoint batches without holding locks during calculation |
| Deposit financial state | Optimistic version check | Detect concurrent withdrawals and other changes |

The aggregate, not the job or batch, is the financial transaction boundary. All writers must participate in the version protocol. Short deposit row locks during claim discovery are acceptable; release them before loading history or calculating. Never block all deposits for the duration of a job.

### 10.2 Claiming a batch with SKIP LOCKED

Illustrative PostgreSQL query inside a short transaction for the active job (assumes a fixed scope boundary):

```sql
SELECT d.id, d.last_interest_evaluated_period, d.opened_date
FROM time_deposits d
WHERE COALESCE(d.last_interest_evaluated_period, DATE '-infinity') < :cutoff
  AND d.opened_date <= :cutoff
  AND d.id <= :scope_max_id
  AND NOT EXISTS (
      SELECT 1 FROM interest_payment_claims c
      WHERE c.time_deposit_id = d.id
  )
ORDER BY COALESCE(d.last_interest_evaluated_period, DATE '-infinity'), d.id
LIMIT :batch_size
FOR UPDATE OF d SKIP LOCKED;
```

For each selected row, insert the claim with its next period, token and expiry in the **same transaction**; commit before calculation. The claim PK is the final protection against duplicate reservations: use `INSERT ... ON CONFLICT DO NOTHING RETURNING ...` and process only actually inserted claims. Row locks alone would disappear on commit. Another worker must not process a deposit merely because it was selected. In a separate bounded claim path, select due retry or expired claims using `FOR UPDATE SKIP LOCKED`, rotate the token and renew the lease atomically. Recheck job scope and current watermark before using reclaimed work. Alternate fresh and retry work to prevent starvation. Keep `FAILED` claims out of automatic claim queries until explicit recovery.

### 10.3 Aggregate version invariant

Every operation changing the balance, plan, effective dates or movement history used by the calculator must increment the aggregate version. Future withdrawals must insert their movement, update balance and increment version atomically; inserting a child row alone does not increment the aggregate version. All SQL writers must follow the same rule. A coherent read snapshot plus the captured version protects both balance and history. No version increment is needed for an operational claim alone.

### 10.4 Atomic settlement and fencing

In one deposit-period transaction, lock and validate the claim token, state and unexpired lease; verify it represents the next unresolved period. Reject stale ownership. Use a conditional financial write with both the expected version and expected previous watermark:

```sql
UPDATE time_deposits
SET balance = balance + :interest_delta,
    last_interest_applied_date = CASE WHEN :interest_delta > 0
        THEN :period_end ELSE last_interest_applied_date END,
    last_interest_evaluated_period = :period_end,
    version = version + 1
WHERE id = :deposit_id
  AND version = :expected_version
  AND last_interest_evaluated_period IS NOT DISTINCT FROM :previous_period;
```

This illustrative SQL applies the original calculator's result, not a replacement calculation. Require exactly one updated row. Delete the matching claim under the validated token in the same transaction; if either write fails, roll back both. For zero interest the watermark and version still advance; the last positive interest date remains unchanged. The application must enforce that `:period_end` is exactly the next period, not merely later than the previous one.

A withdrawal committing after the read changes the version. On conflict, rollback and recalculate only that deposit from fresh data. A stale worker whose lease has been reclaimed cannot commit. Use a consistent locking protocol: fresh discovery locks only unclaimed deposit rows and inserts claims; retry acquisition locks claims alone; settlement locks the existing claim then writes the deposit. Handle transient deadlocks with bounded retries as well. Never keep a claim transaction open while calculating.

## 11. Retry, recovery and operational visibility

This section explains how an accepted job survives failures without losing interest owed or crediting the same monthly period twice (A06, A05, B06, B07). Recovery is automatic for transient failures within the retry budget. A failure affecting one deposit must not prevent unrelated deposits from progressing.

### 11.1 What a transaction commit means here

| Transaction | Changes made durable together | What remains if it rolls back |
| --- | --- | --- |
| Job submission | The job and its immutable effective cutoff | No newly inserted job, assuming the transaction is known to have aborted |
| Batch claim | Reservations, ownership tokens and lease expirations for claimed deposits | No new reservations from that transaction |
| Deposit-period settlement | Interest credit (if positive), last positive payment date, evaluation watermark, version increment and claim deletion | Previous financial state and the existing claim |
| Retry scheduling | Claim status, attempt metadata and next eligible retry time | Previous claim remains; lease recovery can resume work |
| Job finalisation | Terminal job status and completion timestamp | Job remains in its previous state |

The API acknowledges a submission only after job creation (or reuse of an existing durable job). The worker calculates outside the claim transaction and settles each deposit-period independently. A calculation in memory is not a payment; only a successful settlement commit credits interest.

### 11.2 Claim lifecycle

```mermaid
stateDiagram-v2
    [*] --> CLAIMED: lazy discovery commits reservation
    CLAIMED --> RETRY_PENDING: conflict or transient failure
    CLAIMED --> CLAIMED: expired lease reclaimed with new token
    RETRY_PENDING --> CLAIMED: retry due and claimed
    CLAIMED --> FAILED: retry limit or permanent failure
    FAILED --> RETRY_PENDING: explicit recovery
    CLAIMED --> [*]: atomic settlement and claim deletion
```

A claim identifies the next unresolved period of one deposit, rather than a precomputed interest amount. A lease is a time-limited reservation, and the claim token identifies the current acquisition of that reservation. Every new acquisition rotates the token. Claims, attempt metadata and retry timestamps are persisted, not kept solely in worker memory.

### 11.3 Submission failures: before and after the job commit

**Scenario 1 — Job submission transaction fails.** The client requests payment through March. The API attempts to insert the job, but the database transaction aborts before committing. No new job exists and no worker can process work from that failed submission. Return an error, not `202 Accepted`; the caller may resubmit. If the connection drops during commit and the outcome is unknown, do not assume the insert failed: a retry uses the unique effective cutoff to discover or create the job safely.

**Scenario 2 — HTTP response is lost after job commit.** The database successfully commits the March job, but the client times out before receiving the response. Workers may already be processing it. The client submits the same effective cutoff again; the unique constraint prevents another logical job, and the API returns the existing job identity and current state. This is job-level deduplication, separate from deposit-period financial idempotency.

```mermaid
sequenceDiagram
    participant C as Client
    participant A as API
    participant D as Database
    C->>A: Submit March cutoff
    A->>D: Insert job and commit
    D-->>A: Committed
    A--xC: Response lost
    C->>A: Retry March cutoff
    A->>D: Resolve existing job by unique cutoff
    D-->>A: Same job ID and current state
    A-->>C: Existing job details
```

### 11.4 Worker interruption and lease expiry

**Scenario 3 — Worker stops after claiming a batch.** Worker W1 reserves deposits A, B and C at 10:00:00 with leases expiring at 10:00:30, commits the claims, and crashes at 10:00:10. The row locks used to claim work are no longer held, but the durable reservations remain. Other workers leave these deposits alone until their leases expire. At 10:00:31, W2 may reclaim expired claims, rotate the tokens, reload financial data and calculate the next unresolved periods. No manual restart of the job is required.

**Scenario 4 — A slow worker returns after its lease expires.** W1 may have been suspended rather than terminated. If W2 has reclaimed a deposit, W1's original token is stale. W1 must not settle interest, delete the claim or overwrite retry metadata. Validate ownership and lease validity atomically with settlement (section 10.4), and condition retry metadata writes on current ownership. Discard stale calculations. If necessary, renew leases while working, using the current token; renewal cannot revive a reservation already lost to another worker.

While a batch is running, the worker renews its claims in a short PostgreSQL transaction approximately every third of the lease duration. The renewal query skips locked rows, including a claim currently being settled. A skipped token remains eligible for the next renewal while its lease is live. Once renewal detects an expired or reassigned token, the worker discards its pending work. Settlement still validates the token and expiry in its own transaction. Renewal stops when the batch exits, so abandoned claims become recoverable after their latest lease expires.

### 11.5 Financial transaction failures: before and after settlement commit

Consider an eligible Basic deposit with EUR 12,000.00 after January's payment, no subsequent movements, version 5, and a February claim owned by W1. The unchanged calculator returns a EUR 10.00 interest delta for February. The worker must atomically credit the delta, update the last positive payment date, advance the evaluation watermark, increment the version and delete its claim.

**Scenario 5 — Crash before settlement commit.** The worker has issued the financial update but crashes before the transaction commits. The database rolls back the uncommitted changes when the transaction is aborted. February remains unresolved and the claim survives. Once its lease expires, a worker can reclaim it, load fresh inputs and attempt February again.

**Scenario 6 — Crash after settlement commit.** The same worker successfully commits, then crashes before logging success or moving on to another deposit. The February payment is already durable. The watermark excludes February from future discovery, and the deleted claim cannot be retried. March may now be discovered if the active cutoff includes it.

| Durable state | Before settlement | Crash before commit (after rollback) | Crash after commit |
| --- | --- | --- | --- |
| Booked balance | EUR 12,000.00 | EUR 12,000.00 | EUR 12,010.00 |
| Last positive payment date | 31 January | 31 January | 28 February |
| Evaluation watermark | January | January | February |
| Aggregate version | 5 | 5 | 6 |
| February claim | Present | Present; recover after expiry | Deleted |
| February needs another attempt | Yes | Yes | No |

The same atomicity applies to a zero-interest evaluation: the watermark and version advance and the claim is deleted, but the balance and last positive payment date do not change. If the worker cannot determine whether a commit succeeded, it must inspect durable state and current ownership before attempting recovery, never blindly reapply the previous delta.

### 11.6 Optimistic locking conflicts and individual retries

**Scenario 7 — A withdrawal commits during calculation.** W1 reads a deposit with balance EUR 12,000.00 and version 5 and prepares February interest. A withdrawal of EUR 2,000.00 effective in March then commits, recording the movement, changing the booked balance to EUR 10,000.00 and incrementing the version to 6. W1 attempts settlement with expected version 5. The conditional financial update affects zero rows, so W1 rolls back the entire deposit-period settlement. Other deposits in the batch can still commit independently.

If W1 still owns the claim, it schedules a retry in a **new transaction**. Retry metadata cannot be saved inside the failed settlement transaction because that transaction must roll back. At the next attempt the worker reloads the booked balance, withdrawal history, version and watermark, checks eligibility, ownership and the next unresolved period, and invokes the unchanged calculator again (as part of a suitable batch if available). Here the March withdrawal is reversed for the February reference balance, yielding EUR 12,000.00 and EUR 10.00 interest. The successful credit produces a booked balance of EUR 10,010.00, assuming no further changes.

```text
Transaction A: attempt settlement with expected version 5
    Version mismatch -> ROLLBACK (only this deposit-period)
Transaction B: if claim ownership is still valid
    Persist RETRY_PENDING, attempt metadata and next_attempt_at -> COMMIT
Later, after retry becomes due:
    Acquire claim with new token -> COMMIT
    Read fresh financial snapshot and recalculate
    Attempt a new settlement transaction
```

**Scenario 8 — Crash between rollback and retry scheduling.** Transaction A rolls back but the worker crashes before transaction B commits. The existing claim remains durable. Its lease expires, allowing recovery without depending on an in-memory retry callback. A stale worker must not subsequently modify a claim owned by another worker. Transient database failures or deadlocks follow the same bounded recovery principle when the transaction is known to have aborted.

### 11.7 Retry timing and exhaustion

Use bounded exponential backoff with jitter, based on the operational configuration in section 12. Backoff increases the delay between attempts; jitter introduces a small random variation to avoid synchronized retry spikes. The worker persists `next_attempt_at` and continues with other deposits rather than sleeping on a particular claim. Due retries and fresh discovery should both receive processing capacity.

Example with five total attempts (including the initial attempt), one-second initial delay and a 60-second cap, before jitter:

| Attempt | Delay after previous failure |
| --- | --- |
| 1 | None; initial acquisition |
| 2 | 1 second |
| 3 | 2 seconds |
| 4 | 4 seconds |
| 5 | 8 seconds |

Count attempts durably as part of acquisition or otherwise ensure crashes cannot reset the retry budget; do not double-count an attempt during retry scheduling. The exact counting implementation and jitter distribution must be verified by tests. A claim scheduled for a future retry must not be selected early. If ownership has expired or changed, leave the current claim untouched and let the valid owner or lease recovery handle it.

Workers calculate the backoff delay with jitter. PostgreSQL adds it to its clock when persisting a retry and uses that same clock to determine when the retry is due. The injectable business clock remains responsible for financial reference dates. Retry and failure writes return whether the fenced update actually changed the claim. Logs report the recorded transition or flag a rejected update if ownership was lost.

**Scenario 9 — Retry limit exhausted or permanent failure.** Deposit C cannot settle February after its allowed attempts, while deposits A and B complete successfully through April. Persist C's claim as `FAILED` with diagnostic information; do not advance its February watermark. March and April for C remain blocked because their balances depend on February's capitalisation. A and B are unaffected. Once all other work is resolved, the job may terminate as `COMPLETED_WITH_FAILURES`, not `COMPLETED`.

The implemented policy retains the failed claim and requires explicit recovery through `InterestPaymentJobService.requestRecovery(jobId): Boolean`. Under the coordinator lock, the service atomically reopens the owning `COMPLETED_WITH_FAILURES` job only if no job is processing and the owning job has failed claims. Its failed claims become `RETRY_PENDING`, immediately due on the database clock, with a fresh attempt budget. The cutoff, unresolved period and last error are preserved, and previous attempts are accumulated in `previous_attempts` while the claim exists. The next acquisition rotates the fencing token. Resolved periods remain excluded by their watermarks. Later jobs do not automatically adopt or bypass failed claims. An operator-facing invocation mechanism is outside the current two-business-endpoint scope.

### 11.8 When is the job actually complete?

**Scenario 10 — Empty discovery batch while other work exists.** Four workers cooperate on the same job. Three hold claims for 500 deposits each; the fourth receives an empty `SKIP LOCKED` result. This means no fresh work was available to that worker at that instant, not that all interest was paid. There may also be delayed retries, expired claims or temporarily locked rows.

| Durable job state | Finalisation decision |
| --- | --- |
| In-scope deposit has a discoverable unresolved period | Keep PROCESSING |
| Active claim or in-flight settlement exists | Keep PROCESSING |
| Retry is scheduled for a later time | Keep PROCESSING |
| Expired claim is recoverable | Keep PROCESSING |
| All in-scope periods are resolved, including zero-interest evaluations | COMPLETED |
| Only durably failed deposits remain unresolved; none are runnable or in-flight | COMPLETED_WITH_FAILURES; retain failure state |

Determine completion from the fixed job scope, deposit watermarks and claims in a consistent database snapshot, not an empty local batch or an in-memory counter. Coordinate finalisation with the active-job coordinator (section 8.5) and ensure claim acquisition cannot race with a terminal job transition. Do not activate the next job while the current job still has live claims. Avoid updating a hot job counter row on every financial commit.

### 11.9 Operational visibility and verification

Expose structured logs and metrics for unresolved deposits, active claims, retry delays, conflicts, failures, lease expiry, processing latency and job progress. Include job identity, period and sanitised diagnostic context; avoid sensitive financial details. No third business endpoint is added; client visibility remains limited as described in section 7.

Micrometer and Spring Boot Actuator expose application, worker, batch, processing-phase, transaction-commit, retry, lease, JVM and connection-pool metrics. Optional Docker Compose services provide Prometheus, Grafana and PostgreSQL Exporter, with a provisioned dashboard and local `pg_stat_statements` diagnostics. PostgreSQL alone is sufficient for the application; the monitoring stack is not part of the minimum runtime. The Makefile and `SOLUTION.md` provide local execution instructions.

Retry classification uses PostgreSQL SQLSTATE and Spring's exception categories. Transient errors such as deadlocks and serialization failures are eligible for retry. Known permanent errors such as constraint violations are recorded as failures on the first attempt. Unknown database errors retain the bounded retry policy and log a stack trace with exception messages removed.

The design targets at-least-once work execution with an effectively-once financial effect per deposit and period, provided the version, contiguous watermark, claim fencing and atomic settlement invariants are enforced. The recovery scenarios are covered by the test catalogue in section 13.6 (`REC-01`–`REC-14`), together with submission and deduplication tests in section 13.4. These guarantees are design targets until validated against real PostgreSQL transactions.

## 12. Configuration

Keep business rules (calendar month-end, eligibility thresholds, annual rates, one payment per period) in the domain or immutable calculator. A mutable `application.yaml` payment day could change contract semantics and cause double or missed payments without a migration policy. Future product-specific calendars can be introduced through a versioned domain policy if required, not by adding speculative implementations now.

Operational configuration is appropriate. Selected local defaults (worker `enabled` defaults to true in the typed configuration):

```yaml
interest-payment:
  business-timezone: UTC
  worker:
    enabled: true
    batch-size: 500
    concurrency: 4
    polling-interval: 2s
    max-attempts: 5
    initial-retry-delay: 1s
    max-retry-delay: 60s
    lease-duration: 30s
```

UTC is the selected business timezone for the kata (see `ASSUMPTIONS.md`). Confirm the contractual timezone before production; changing it may change close boundaries. Use a clock abstraction for deterministic tests, and measure lease duration, throughput, memory use and contention before selecting real operational values. Validate positive batch size and concurrency at startup; bind configuration through typed properties. No Reactor/WebFlux dependency is needed. No automated monthly payment scheduler is required by the kata; polling workers process accepted durable requests. The polling interval applies to idle or unsuccessful polls, not to successfully processed batches (section 9.4).

Larger batches can spend more time loading history, calculating and waiting for their individual settlements. The batch can run beyond its initial lease while renewals succeed. Size the lease to allow for claim acquisition, database contention and scheduling delays, and keep each individual settlement short enough to finish under its fenced lease. Reserve database pool capacity for renewal as well as polling and settlement.

## 13. Testing strategy

**Test ID legend:** CAL = calculator characterization; BUS = business policy; API = HTTP/job lifecycle; DB = database persistence and claims; CON = concurrency; REC = recovery; OPS = operational configuration and performance. P0 = essential; P1 = robustness; P2 = performance/scale. The Decision IDs column links each test to section 2 (`B` business, `A` architecture); test IDs are not decision IDs.

### 13.1 Test architecture and tooling

Write tests in Kotlin using JUnit 5 and Spring Boot integration tests backed by a real PostgreSQL instance managed by Testcontainers. PostgreSQL-specific locking, transaction isolation, constraints and expression indexes are part of the design, so H2 or a mocked repository cannot establish the relevant guarantees. Use the same database migrations as the application and pin the container image to the selected PostgreSQL major version. No WebFlux or reactive testing infrastructure is required.

| Layer | Tooling | Purpose |
| --- | --- | --- |
| Calculator characterization | Plain JUnit 5, parameterized tests | Preserve the original calculator's exact behaviour without loading Spring |
| Domain / application unit tests | JUnit 5, limited test doubles at ports | Calendar, cutoff, historical balance preparation, catch-up ordering and result mapping |
| Persistence integration | Spring context or focused JDBC slice + Testcontainers | Real SQL, migrations, constraints, indexes, optimistic writes and claim queries |
| Worker integration | `@SpringBootTest` + Testcontainers | Batch execution, transaction boundaries, leases, retries, recovery and job completion |
| HTTP end-to-end | `@SpringBootTest(webEnvironment = RANDOM_PORT)` + Testcontainers + blocking HTTP client | Both business endpoints, durable acceptance and observable eventual results |
| Performance / operational checks | Separate opt-in suite against PostgreSQL | Query plans, throughput, contention and bounded resource use |

Use `@DynamicPropertySource` to configure the container datasource (or Spring Boot `@ServiceConnection` if supported by the selected version). Reuse a container within a test suite where practical; isolate test data, not the database semantics. Do not wrap concurrent or HTTP end-to-end tests in a test-managed rollback transaction: workers need independently committed fixtures and separate connections. Disable automatic polling by default in deterministic integration tests and invoke the real worker tick explicitly; keep a small end-to-end suite with polling enabled. Inject a controllable business `Clock`; use controlled database timestamps/expired lease fixtures for database-clock semantics. Use a bounded condition wait (e.g. Awaitility) for eventual assertions, not fixed sleeps.

Priority: **P0** = essential acceptance/financial safety; **P1** = operational robustness and additional boundaries; **P2** = opt-in performance verification. The following tables preserve the original implementation backlog and its stable scenario IDs. Test execution evidence is recorded separately under References and verification status.

### 13.2 Calculator characterization — immutable original method

Each boundary case below uses an independent deposit with balance 12,000.00. Verify these expectations against the selected Kotlin starter before implementing additional policies. Never change the calculator to make an orchestration test pass.

| ID | Plan | Age (days) | Expected balance | Priority | Decision IDs |
| --- | --- | ---: | ---: | --- | --- |
| CAL-01 | Basic | 29, 30 | 12,000.00 | P0 | A12, B09 |
| CAL-02 | Basic | 31 | 12,010.00 | P0 | A12, B09 |
| CAL-03 | Student | 30 | 12,000.00 | P0 | A12, B09 |
| CAL-04 | Student | 31, 365 | 12,030.00 | P0 | A12, B09 |
| CAL-05 | Student | 366 | 12,000.00 | P0 | A12, B09 |
| CAL-06 | Premium | 44, 45 | 12,000.00 | P0 | A12, B09 |
| CAL-07 | Premium | 46 | 12,050.00 | P0 | A12, B09 |
| CAL-08 | Unknown | 100 | 12,000.00 | P0 | A12, B09 |

| ID | Scenario | Expected result | Priority | Decision IDs |
| --- | --- | --- | --- | --- |
| CAL-09 | Two direct eligible Basic invocations on same deposit | 12,020.01; original method is not itself idempotent | P0 | A12 |
| CAL-10 | Same independent inputs as whole list, partitioned lists and singleton lists | Identical balances and last positive-interest dates per deposit | P0 | A02, A12 |
| CAL-11 | Zero balance or rounded-zero interest | Zero gross interest leaves the date unchanged; positive gross interest rounded to zero leaves the balance unchanged but advances the original calculator input date | P0 | B11, A12 |
| CAL-12 | Positive interest and existing last payment date | Reference date written as defined by starter | P0 | A12 |
| CAL-13 | Rounding near half-cent and decimal boundaries | Literal expected values verified against original Java numeric semantics | P0 | A12, B09 |
| CAL-14 | Empty input list / mixed plans | Empty is safe; each independent result matches characterization | P1 | A02, A12 |

Keep the original starter tests. Expected money amounts must be literal independent fixtures, not a second implementation of the calculator. Verify source immutability separately with a diff against the starter.

### 13.3 Calendar, catch-up and historical balance tests

Use independent fixtures with explicit opening dates, watermarks and booked balances. Unless otherwise stated, financial examples use an eligible Basic deposit and complete withdrawal-only history. Test the policies as units and repeat the critical scenarios through the real worker and database.

| ID | Scenario | Expected result | Priority | Decision IDs |
| --- | --- | --- | --- | --- |
| BUS-01 | Omitted date, clock fixed to 3 March 2026 | Request date 3 March; cutoff 28 February | P0 | B01, B03 |
| BUS-02 | Explicit 15 April; 30 April before close; 30 April requested on 1 May | Cutoffs 31 March, 31 March, 30 April respectively | P0 | B01, B03 |
| BUS-03 | Future date | Rejected; no job or financial write | P0 | B01 |
| BUS-04 | Leap February, short months, December–January transition | Correct month-end sequence including 29 February | P1 | B03 |
| BUS-05 | Worker crosses month boundary after job acceptance | Persisted cutoff unchanged | P0 | B03, A01 |
| BUS-06 | Newly opened deposit, no watermark | Starts at opening month's close; no evaluation before opening | P0 | B11 |
| BUS-07 | Initially ineligible month then eligible month | First advances watermark without credit; later credits normally | P0 | B09, B11 |
| BUS-08 | Student crosses day 365 during catch-up | Eligible historical closes paid; later closes resolved without credit | P0 | B04, B09, B11 |
| BUS-09 | Expired Student / unknown plan / rounded-zero balance | Watermark reaches cutoff; last payment date unchanged for zero results; no infinite reselection | P0 | B09, B11, A08 |
| BUS-10 | January already settled, April requested after close, no movements | February 10.00, March 10.01, April 10.02; booked balance 12,030.03 from 12,000.00 | P0 | B02, B04 |
| BUS-11 | Same request during April before close | Only February and March settled; 12,020.01 | P0 | B03, B04 |
| BUS-12 | Catch-up with withdrawals from section 4 | Credits 9.17, 7.51, 7.10; final balance 8,523.78 | P0 | B04, B05 |
| BUS-13 | Current 8,000; March withdrawal 1,000; settle February | Historical input 9,000; credit 7.50; persisted balance 8,007.50 (not 9,007.50) | P0 | B05 |
| BUS-14 | Withdrawal on close date versus one day after | Same-day debit included; later debit reversed only for historical input; no duplicate debit | P0 | B05 |
| BUS-15 | Multiple withdrawals including ones after job cutoff | All booked debits strictly after each close reversed; unrelated deposits' withdrawals ignored | P0 | B05 |
| BUS-16 | Normal withdrawal after settled month | Prior credit unchanged; subsequent month's input reflects debit | P0 | B05, B10 |
| BUS-17 | Controlled seed fixture with recorded withdrawals | Seed balances and movements satisfy the supported reconstruction contract; literal historical balances match | P0 | B10, B05 |
| BUS-18 | Same month submitted repeatedly, including different request dates resolving to same cutoff | One logical job and at most one credit per deposit-period | P0 | B02, B06 |
| BUS-19 | April submitted before February | Earlier periods resolved first; later February request cannot reopen them | P0 | B04, B07 |
| BUS-20 | February blocked, March and April pending | No later settlement for that deposit; independent deposits continue | P0 | B07, B08, A06 |
| BUS-21 | Deposit opened after cutoff | Not claimed or modified | P0 | B11, A08 |
| BUS-22 | Existing watermark already at or beyond cutoff | No credit, no date regression, no new claim | P0 | B06, B07 |
| BUS-23 | Mixed reference periods in one claimed batch | Calculator called with subsets sharing a reference date; correct independent results | P0 | A02 |
| BUS-24 | Detached historical calculation input | No accidental persistence of reconstructed principal | P0 | A02, B05 |

BUS-17 verifies the controlled data fixture, not detection of unknown movements. A future ledger integration would require separate tests if introduced.

### 13.4 API and job lifecycle integration tests

| ID | Scenario | Expected result | Priority | Decision IDs |
| --- | --- | --- | --- | --- |
| API-01 | GET with no deposits | 200 and empty array | P0 | A11 |
| API-02 | GET mixed deposits, with and without withdrawals | Required fields, correct associations, empty withdrawal list where applicable | P0 | A11 |
| API-03 | POST with supplied/omitted date, worker paused | Accepted job visible in DB after response; balances unchanged; no claims or calculator invocation yet | P0 | A01, A11, A13 |
| API-04 | Malformed date / future date | 400; no job persisted | P1 | B01, A11 |
| API-05 | Durable enqueue fails | No success response and no committed job | P0 | A01, A11 |
| API-06 | Duplicate requests, including concurrent submissions | Same logical operation ID; one row for cutoff | P0 | B06, A01 |
| API-07 | Lost acceptance response followed by resubmission | Existing job returned; no duplicated payment | P0 | B06, A01 |
| API-08 | Resume real polling after acceptance | Eventually correct balances, watermarks and terminal job state | P0 | A01, B04 |
| API-09 | GET during processing | Only committed states; partial progress allowed; no uncommitted balance visible | P0 | B08, A11 |
| API-10 | Empty eligible scope | Job completes without financial writes | P0 | A01, A08 |
| API-11 | OpenAPI contract | Exactly two business operations; optional date and async semantics documented | P1 | A11 |
| API-12 | Two distinct cutoffs submitted while first active | One active global job; next waits; older cutoff can become a no-op | P0 | A01, B07 |

Assert the selected acceptance status (`202`, see section 7) rather than assuming the job has completed when HTTP returns. Verify the endpoint does not scan deposits or materialize per-deposit tasks (e.g. targeted SQL capture with a representative fixture, not a fragile elapsed-time assertion).

### 13.5 Persistence, claims and concurrency tests

Use PostgreSQL with real independent transactions. Orchestrate interleavings with `CountDownLatch`, `CyclicBarrier` or a test hook at a precise boundary. Use bounded waits, propagate exceptions from worker futures, and inspect persisted state after commit. Ensure the connection pool has enough connections for all actors and the assertion thread. A withdrawal test helper must atomically insert the withdrawal and update balance/version, following the future writer contract; do not add a public withdrawal endpoint just to test concurrency.

| ID | Scenario | Expected result | Priority | Decision IDs |
| --- | --- | --- | --- | --- |
| DB-01 | Run migrations against empty PostgreSQL | Required tables, FKs, unique job cutoff, claim PK, versions and watermark index exist | P0 | A10, A03, A04, B06, B11 |
| DB-02 | Two workers discover batches simultaneously | Disjoint successfully claimed deposits; each batch <= configured size | P0 | A04, A08, A13 |
| DB-03 | Worker A holds a short discovery row lock | Worker B skips locked row and claims other work | P0 | A04 |
| DB-04 | A commits claim and releases discovery locks | B cannot claim same deposit while durable claim exists | P0 | A04 |
| DB-05 | Competing inserts for same deposit claim | At most one wins; losing worker does not process it | P0 | A04 |
| DB-06 | NULL, older, equal and later watermarks | Only unresolved in-scope rows selected; respects opening date and scope boundary | P0 | A08, B11 |
| DB-07 | Concurrent job activation by two instances | Only one global job becomes active | P0 | A01, A04 |
| CON-01 | Withdrawal commits between financial read and settlement | Stale version rejected; no stale credit or watermark advance; retry reloads history | P0 | A03, B05, A13 |
| CON-02 | Three deposits in batch, one version conflict | Two independent commits; only failed deposit retried | P0 | A03, A05, B08, A13 |
| CON-03 | Two workers attempt same deposit-period after lease reclaim | Only current token can settle; one credit at most | P0 | A04, B06 |
| CON-04 | February in progress; another worker attempts March | March cannot overtake February, even if optimistic versions would otherwise match | P0 | B07, A04 |
| CON-05 | Zero-interest result computed on stale version | Watermark not advanced; claim retained for fresh evaluation | P0 | A03, B11 |
| CON-06 | Concurrent withdrawal during calculation after claim commit | Withdrawal can commit without waiting for calculation's full duration; stale calculation cannot commit | P0 | A03, A04 |
| CON-07 | JDBC withdrawal test fixture fails after inserting movement | Both movement and booked balance/version rollback; validates the writer protocol, not a production withdrawal endpoint | P1 | A03, B10 |
| CON-08 | Version matches but expected previous watermark does not | Conditional update fails; no gap or duplicate payment | P0 | A05, B06, B11 |
| CON-09 | Retry after another valid settlement | Recheck current watermark; never pay already resolved period | P0 | B06, A06 |

**Reference concurrency fixture (CON-01):** start with 12,000.00, an eligible Basic deposit, and a closed February period. Pause the worker after preparing the input. Commit a normal March withdrawal of 2,000.00, bumping the version; resume settlement and assert rollback. On retry the historical February balance is still 12,000.00 (10,000.00 + 2,000.00), and the final booked balance is 10,010.00. Assert exactly one positive credit and a February watermark. This proves that a version conflict need not change historical interest, but must still cause a fresh read and prevent overwriting the withdrawal. A separate history-preparation test covers movements effective on the reference date; do not introduce retroactive withdrawals into settled periods.

### 13.6 Failure, retry and recovery tests

| ID | Scenario | Expected result | Priority | Decision IDs |
| --- | --- | --- | --- | --- |
| REC-01 | Worker dies after durable claim, before calculation | Claim survives; expired lease reclaimed with new token | P0 | A04, A06 |
| REC-02 | Failure after financial update but before claim deletion/commit | Both balance and watermark rollback; claim remains | P0 | A05, A06 |
| REC-03 | Worker dies after settlement commit | Restart cannot duplicate payment; claim already removed | P0 | A05, B06 |
| REC-04 | Failure after rollback but before retry metadata commit | Lease expiry enables recovery; no lost work | P1 | A06 |
| REC-05 | Retry not yet due | Not selected until nextAttemptAt; other work continues | P0 | A06 |
| REC-06 | Transient conflict resolves within retry limit | Worker automatically schedules retry; fresh calculation succeeds using updated data; no duplicate credit | P0 | A03, A06 |
| REC-07 | Retry limit exhausted | Failed claim retained; later periods blocked only for affected deposit | P0 | A06, B07 |
| REC-08 | Expired lease / stale owner writes retry metadata or result | Token check rejects stale action; current claim unaffected | P0 | A04, A06 |
| REC-09 | Empty discovery while other worker holds live claim | Job remains active | P0 | A01, A04 |
| REC-10 | Only delayed retry / expired claim remains | Job not prematurely complete; retry/reclaim occurs | P0 | A01, A06 |
| REC-11 | All remaining work durably failed | COMPLETED_WITH_FAILURES; unresolved watermark and recovery data retained | P0 | A01, A06, B08 |
| REC-12 | Explicit recovery of failed claim | Owning job reopens only when no job is active; original period and error retained, attempt budget reset, fresh token on acquisition; original period resumes before subsequent ones | P1 | A06, B07 |
| REC-13 | Restart application against same database | Durable jobs, retry metadata, claims and settled progress retained | P0 | A01, A06 |
| REC-14 | Transient deadlock / database timeout | Bounded retry, no global rollback of earlier independent commits | P1 | A06, A05 |

Use a new transaction for each retry; verify actual rollback, not just exception handling. Inject faults at transaction boundaries for deterministic tests; distinguish these simulations from an actual process-kill/restart test. Avoid relying on an in-memory scheduler for recovery assertions.

### 13.7 Configuration, indexing and performance checks

| ID | Scenario | Expected result | Priority | Decision IDs |
| --- | --- | --- | --- | --- |
| OPS-01 | Configure small batch size (e.g. 2), process 5 deposits | No claim/calculation batch exceeds limit; all eventually resolve | P0 | A07, A02, A08 |
| OPS-02 | Multiple worker threads and limited connection pool | Bounded configured concurrency; no thread per deposit | P1 | A07, A09 |
| OPS-03 | Invalid batch size, concurrency or retry settings | Configuration validation fails at startup as appropriate | P1 | A07 |
| OPS-04 | Representative data with many already evaluated deposits and few pending | Inspect `EXPLAIN (ANALYZE, BUFFERS)` for actual claim query; verify matching watermark expression index is usable | P2 | A10, A08 |
| OPS-05 | Large withdrawal history across many deposits | Inspect plan for deposit/date lookup and measure preparation query count | P2 | A10, B05 |
| OPS-06 | Large catch-up backlog with concurrent normal withdrawals | Measure throughput, conflict rate, lease expiry, connection utilisation and memory; no duplicate credits or gaps | P2 | A03, A06, A09 |
| OPS-07 | Acceptance with increasing deposit counts | Measure enqueue latency separately; inspect executed SQL for absence of eager deposit discovery or claim materialisation; indexed maximum-ID lookup is permitted | P2 | A01, A08 |

Index existence alone does not demonstrate index efficiency. PostgreSQL may legitimately choose sequential scans for small tables or high-selectivity results; do not assert an exact query plan in normal CI. Seed representative distributions, run ANALYZE, and document measurements separately. No production SLA or numeric throughput target has been agreed.


### 13.8 Definition of done and execution order

1. Run the existing starter suite unchanged and add literal CAL characterization tests; keep them green.
2. Define the ports, records and minimum compilable stubs for the first vertical slice. Stubs must fail explicitly (e.g. `UnsupportedOperationException`), not return misleading successful results.
3. Write the P0 acceptance tests before implementing their corresponding behaviour. Start with fixed-clock calendar and historical-balance unit tests, then PostgreSQL migration, discovery and settlement tests; confirm the new tests fail for the intended missing behaviour (red).
4. Implement the smallest slice to make each test pass (green), then refactor outside the calculator. Add worker, HTTP, concurrency and recovery acceptance tests before enabling the corresponding features. Use real Spring/Testcontainers transactions for locking guarantees.
5. Keep each completed slice green; run the full suite regularly. Add P1 and P2 tests incrementally, with load tests separate from routine CI.

This is test-first/TDD by vertical slice, not a requirement to write all 87 tests before implementing any code. Some integration tests need minimal wiring and schema to start; create that scaffolding first, then make the actual behaviour fail and implement it. Do not modify the calculator to satisfy a new policy.

For financial assertions check exact monetary values, last positive payment date, contiguous evaluation watermark, version transitions, withdrawal records and claim state. For asynchronous assertions check committed job state and eventual outcomes within a bounded timeout. No test should depend on system today, arbitrary sleep, or execution order. Run unit and PostgreSQL integration suites in CI with a Docker-compatible runtime; document the actual build commands after selecting the build tool. All P0 tests should pass before submission; prioritise P1 and P2 based on time available. Do not claim coverage percentages, performance guarantees or successful test execution until measured.

## 14. Trade-offs and remaining limitations

| Issue | Position / required action |
| --- | --- |
| Calculation vs. orchestration | The original method remains the authority for one monthly calculation. A direct one-call wrapper would be simpler but would not address the selected policies for catch-up, historical balances and repeated requests. The application implements these policies around the unchanged method. |
| Historical completeness | Unresolved schema limitation: the starter lacks top-up and full movement history. Use controlled withdrawal-only data for the exercise; obtain a ledger if other movements are supported. No speculative detection or status is implemented. |
| Date semantics | Closed calendar month-end, with optional date defaulting to business today; see section 3.4 and `ASSUMPTIONS.md`. |
| Acceptance status | `202 Accepted` acknowledges durable work rather than completed financial settlement. |
| Client progress | No extra business endpoint; accepted trade-off for the kata. Duplicate submissions can return existing job state; internal visibility is required. |
| Scale | Millions of accounts are a design scenario, not an assignment SLA. Benchmark before claiming scalability. Jobs, lazy claims and workers add complexity for a take-home, but avoid eagerly materializing tasks. |
| Migration baseline | Seeded last payment dates must imply a contiguous resolved history, or require reconciliation evidence. |
| Technology and timezone | Kotlin/JVM (JDK 17), Spring MVC, Spring JDBC, PostgreSQL and UTC are selected. |
| Recovery access | Explicit recovery is available through the internal service; operator-facing invocation is a future extension. |
| Settlement throughput | Individual commits isolate failures; consolidating SQL or batching commits was deliberately deferred. See section 9.4. |
| Late financial adjustments | Backdated movements into settled periods and interest reconciliation are out of scope. |

Alternatives deliberately rejected for this design: fixed 30-day scheduling; interest on the current balance for historical months; daily-only deduplication; skipping missing months; a global financial transaction; global financial locking; recalculating all deposits after a single conflict; precomputing definitive interest in the request; and relying solely on an in-memory queue.

## 15. Implementation and submission checklist

The following is the original test-first implementation and submission checklist supplied with the plan. It is retained as a historical specification rather than a live claim that every item was independently reverified during this documentation update.

- [ ] Use the Kotlin starter exclusively for the solution and run its baseline tests. Configure the Kotlin JVM target and toolchain to JDK 17.
- [ ] Add literal expected-value calculator regression tests without editing the original calculator.
- [ ] Define the three repository interfaces, data contracts and minimal compilable concrete classes from section 6.3, Spring wiring and test harness; no financial behaviour yet.
- [ ] Write the first P0 unit and Spring/Testcontainers acceptance tests from section 13 before their production implementation; verify intentional red failures. Continue red–green–refactor for each subsequent slice.
- [ ] Create required schema, version field, job/claim persistence, evaluation watermark and indexes and controlled seed data, guided by persistence tests.
- [ ] Implement retrieval endpoint and Swagger contract.
- [ ] Implement date resolution, monthly calendar, historical balance resolver and contiguous catch-up policy.
- [ ] Implement lazy claim uniqueness, chronological readiness and durable job acceptance.
- [ ] Implement TimeDepositService batch calculation and individual settlement; implement InterestPaymentWorker polling, claims and delegation. Preserve detached inputs, optimistic settlement and atomic watermark advancement and claim deletion.
- [ ] Implement retries, ownership fencing, lease recovery and operational diagnostics.
- [ ] Implement and pass the P0 scenarios in section 13 using JUnit 5 and Spring Boot with PostgreSQL Testcontainers; verify the calculator source remains unchanged.
- [ ] Run P1 robustness tests and opt-in P2 query-plan/load checks as time permits; record actual results.
- [ ] Document assumptions and justifications in `ASSUMPTIONS.md`, including the API behaviour differences and history limitations.
- [ ] Document actual AI harness/agent setup, model usage and approximate real costs/tokens in `AI_USAGE.md`.
- [ ] Provide clear Swagger instructions and validate that only two business endpoints exist.
- [ ] Use a public personal fork, atomic commits, and email the repository link within the deadline. Do not open a PR or branch in the upstream repository.

### References and verification status

- [Original assignment README](https://github.com/ikigai-digital/time-deposit-take-home-kata/blob/main/README.md), reviewed on 2026-12-05.
- Version 1.0 was reconciled against the final implementation snapshot available on 2026-12-06. SQL drafts, worked scenarios and the original test catalogue remain design specifications; the source and migrations are authoritative for exact implementation details.
- The Maven reports supplied with that snapshot record 27 unit/characterization tests and 71 integration tests passing, with zero failures or errors; four optional performance tests were skipped in that execution. Additional scheduling, lease and recovery regression tests complement the original 87 scenario IDs. No fresh test execution was performed as part of this documentation update.
- Local performance observations and their limitations are recorded in section 9.4. See [SOLUTION.md](SOLUTION.md) for build and verification commands.
