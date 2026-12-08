# Implementation plan

Build a REST API and persistence around the existing calculator without changing its results.
The order is: pin the calculation with tests, refactor it, then add the database and the API.

## Stack

Java 25, Spring Boot 4.2.0, PostgreSQL, Flyway, JPA, springdoc 3.2.1 (Swagger UI),
Testcontainers 2.0.5, ArchUnit.

## Design decisions

| Topic | Decision |
|-------|----------|
| Retrieve deposits | `GET /time-deposits` |
| Update balances | `POST /time-deposits/balance-updates?asOfDate=2024-02-15`, returns `204`. It is a POST because every call adds interest, including repeat calls for the same date. |
| As-of date | Optional. Past and future dates are accepted. The default is today in UTC, taken from an injected `Clock`. |
| Starter classes | `TimeDeposit` and `TimeDepositCalculator` keep their package and signatures, so the original test runs unmodified. |
| Money | `double` in the calculation, `NUMERIC(15,2)` in the database. The persistence adapter rounds to 2 decimal places. |
| Read side | A separate `record` model that includes `withdrawals`. They are only returned and never affect the calculation. |
| Concurrent updates | One transaction with `SELECT … FOR UPDATE`, so concurrent calls run one after another. |
| Database names | `timeDeposits`, `openedDate` and so on, exactly as in the README, as quoted identifiers. |

## Package structure

```text
org.ikigaidigital
├── TimeDeposit, TimeDepositCalculator    starter classes
├── TimeDepositApplication
├── domain/interest                       InterestPolicy and the three plans
├── application                           ports and the two use cases
├── adapter/in/web                        controller, DTOs
├── adapter/out/persistence               JPA
└── config                                bean wiring, Clock
```

## Steps

Every step leaves the build green. Step 1 is three commits; each other step is one.

- [ ] **1. Preparation.** Remove the unused language starters; move to Java 25 and update the README;
  add the Claude Code files.
- [ ] **2. Calculation tests.** Assert literal values for the age boundaries 30/31, 45/46 and 365/366,
  the 18.00 `basic` rounding case, an unknown plan, a repeat run and the interest date. The calculator
  stays unchanged.
- [ ] **3. Interest policies.** Move the plan rules into `InterestPolicy` implementations, so that a new
  plan is a new class. The tests from step 2 pass without edits.
- [ ] **4. Application skeleton.** Add Spring Boot, the Maven Wrapper and a `compose.yaml` with PostgreSQL.
- [ ] **5. Persistence.** Add the migration for both tables, the JPA adapter, and seed data kept separate
  from the schema migration. Test with Testcontainers.
- [ ] **6. Use cases.** Implement retrieval and update behind ports. Test two concurrent updates.
- [ ] **7. REST and Swagger.** Add the two endpoints. Test them end to end, with and without a date, and
  check that the OpenAPI document has exactly two operations.
- [ ] **8. Architecture test.** Use ArchUnit to check that the domain and the use cases do not depend on
  adapters, Spring MVC or JPA.
- [ ] **9. Documentation and final check.** Describe in the README how to run the application and call the
  endpoints through Swagger. Complete `ASSUMPTIONS.md` and `AI_USAGE.md`. Run the `code-reviewer` agent
  and `/submission-check`.

## Topics for ASSUMPTIONS.md

The reasoning for each belongs in that file:

- repeat runs for the same date;
- past and future as-of dates;
- the time zone that defines "today";
- whether withdrawals are already reflected in the balance;
- the stored precision of balances between runs.
