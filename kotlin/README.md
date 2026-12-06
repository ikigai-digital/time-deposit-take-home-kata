# Kotlin time deposit service

## Run locally

Run `make up` and `make run` from the repository root. See the [local setup and monitoring URLs](../README.md#run-the-kotlin-solution-locally) and the [demo and load datasets](../README.md#local-datasets).

## Try the API in Swagger

1. Open [Swagger UI](http://localhost:8080/swagger-ui/index.html).
2. Expand **GET /time-deposits**, then select **Try it out** and **Execute** to see the booked balances and withdrawals.
3. Expand **POST /time-deposits/update-balances**, then select **Try it out**. Enter a date in `YYYY-MM-DD` format, such as a past month-end, or leave it blank to use business today. Select **Execute**.
4. The response is `202 Accepted` with an operation ID and an effective cutoff. Resubmit the same cutoff to see the existing job's current status. Run the GET again to see the balances already committed by the worker.

The [OpenAPI document](http://localhost:8080/v3/api-docs) describes both business operations.

## Code structure

- `controller`, `service` and `worker` handle HTTP, business workflows and background processing.
- `domain` holds the models, calendar and historical balance rules, and the adapter for the original calculator.
- `repository` holds the three persistence contracts. `repository.postgres` implements them with Spring JDBC and keeps SQL and row mapping together.
- `configuration` wires the policies, business clock and worker settings. `observability` contains metrics and failure diagnostics.

## Verify

- `mvn test` runs the unit and calculator characterization tests.
- `mvn verify` also runs the integration suite against PostgreSQL via Testcontainers.
- `mvn verify -Dkata.performance=true` also runs the opt-in PostgreSQL query plan and load checks.

Local verification on PostgreSQL 16 passed 25 unit tests and 75 integration tests, including all four opt-in checks. PostgreSQL used the evaluation watermark index for selective claim discovery and the deposit/date index for a single batched withdrawal lookup. The catch-up check settled three periods for 300 deposits while posting 80 withdrawals, with the expected final balances and watermarks.

## Operate

The worker settings are under `interest-payment.worker` in [application.yaml](src/main/resources/application.yaml). Polling is enabled by default and can be paused with `INTEREST_PAYMENT_WORKER_ENABLED=false`. The app records job transitions, retry decisions and settlement outcomes. Health is available at `/actuator/health`, and Prometheus scrapes Micrometer metrics from `/actuator/prometheus`.

After investigating an exhausted claim, an operator integration can call `InterestPaymentJobService.requestRecovery(jobId)` inside the application. It returns `true` when it reopens the original job and makes its failed claims runnable for the same unresolved periods with a fresh retry budget. It returns `false` when another job is processing, the job is ineligible or it has no failed claims of its own.
