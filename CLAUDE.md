# Time Deposit Kata

Take-home assignment: build a REST API and persistence around an existing interest calculator.
`README.md` is the spec; read it before planning or changing scope. Only the Java starter is used.

## Commands

Run from the repository root:

- Unit tests: `./mvnw -f java/pom.xml test`
- Unit and PostgreSQL integration tests (Docker required): `./mvnw -f java/pom.xml verify`
- One class: `./mvnw -f java/pom.xml test -Dtest=TimeDepositCalculatorTest`

## Working agreements

- The calculator's results are frozen: the same inputs produce the same balances, to the cent.
- The API has exactly two endpoints. Seed data goes in through the database.
- Commits are atomic: one purpose each, with the build green. The user decides when to commit and push.
- When the spec leaves something open, record what was unclear, what was assumed and why in
  `ASSUMPTIONS.md`, the only home for assumptions.
- When the agent setup or models change, update `AI_USAGE.md`.
